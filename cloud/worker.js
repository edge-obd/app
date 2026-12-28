// The EDGE-OBD cloud: takes cleaned trips from phones whose owner said yes, and keeps them in a private GitHub repository.
// The phone never has a key to that repository. It lives here only, as the secret GITHUB_KEY. No packages, no build step.
//
//   PUT    /v1/trips/<trip>   one trip, gzip as base64 text
//   GET    /v1/trips          the trips of this phone's own folder
//   GET    /v1/trips/<trip>   one of them back, gzip
//   DELETE /v1/trips/<trip>   takes one out of the folder
//   GET    /v1/feedback       what the analysis says about the trips of this phone, or 404 while there is nothing yet
//   POST   /v1/news           an e-mail address that wants to hear about new things, never together with a folder
//   DELETE /v1/news           takes that address off the list
//
// Every phone makes up a long random secret. Its checksum is the name of the phone's folder, so nobody can find or open
// a folder without the secret, and nothing here says who somebody is. Addresses are not stored.
//
// The free plan gives 10 ms of processor time for a request. So a trip is not unpacked or checked here: GitHub answers
// with git's own checksum of what it stored, and the phone compares that with its own.

export const TERMS = "2"; // The version of docs/TERMS.md that the owner of the phone agreed to. Without it nothing is taken.
const STILL = ["1"]; // Older versions that apps in use still send. Take one out when no phone shows it any more.
export const LIMITS = {
  chars: 2_000_000,             // Of base64: 1.5 MB packed, about six hours of driving.
  folderDay: 60,                // Trips of one phone in a day, also when it catches up.
  folder: 5_000,                // Trips of one phone in all.
  day: 3_000,                   // Trips of everybody in a day. GitHub takes 500 new files an hour.
  newFolders: 300,              // New phones in a day.
  bytes: 4_000_000_000,         // Of everybody. GitHub asks to keep a repository below 5 GB.
  newsDay: 200,                 // New addresses in a day.
};

const SECRET = /^Bearer ([A-Za-z0-9_-]{43})$/; // 32 random bytes.
const TRIP = /^[a-z0-9]{1,16}-20\d\d-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])-[0-9a-f]{16}$/;
const GZIP = "H4sI"; // How every gzip file starts in base64.

const reply = (status, value) => new Response(JSON.stringify(value), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
const today = () => new Date().toISOString().slice(0, 10);

/** The folder of the phone that asks, or null. */
async function folderOf(request) {
  const secret = SECRET.exec(request.headers.get("Authorization") ?? "")?.[1];
  if (!secret) return null;
  const sum = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(secret));
  return [...new Uint8Array(sum)].slice(0, 12).map((b) => b.toString(16).padStart(2, "0")).join("");
}

/** The off switch: the variable CLOSED at Cloudflare. While it is there nothing new is taken. Reading, deleting and leaving the news list still work. */
const closed = (env) => !!env.CLOSED && !/^(no|off|false|0)$/i.test(String(env.CLOSED).trim());

const ready = (env) => typeof env.GITHUB_KEY === "string" && env.GITHUB_KEY.length >= 20 && /^[\w.-]+\/[\w.-]+$/.test(env.REPOSITORY ?? "");
const pathOf = (folder, trip) => `trips/${folder}/${trip}.trip.gz`;

function gitHub(env, method, path, body, accept = "application/vnd.github.object+json") {
  return fetch(`https://api.github.com/repos/${env.REPOSITORY}/contents/${path}`, {
    method, body, redirect: "manual",
    headers: { Authorization: `Bearer ${env.GITHUB_KEY}`, Accept: accept, "X-GitHub-Api-Version": "2022-11-28", "User-Agent": "EDGE-OBD" },
  });
}

/** Two phones at the same moment get in each other's way at GitHub. Then once more, a little later. */
async function write(env, method, path, body) {
  for (let left = 2; ; left--) {
    const answer = await gitHub(env, method, path, JSON.stringify(body));
    if (answer.status !== 409 || left === 0) return answer;
    await new Promise((done) => setTimeout(done, (env.WAIT_MS ?? 400) * (1 + Math.random())));
  }
}

/** Never passes on what GitHub said: it could name the repository. The phone keeps the trip and tries again. */
function trouble(answer) {
  console.error("GitHub answered", answer.status);
  return reply(503, { error: "try again later" });
}

async function put(request, env, folder, trip) {
  if (![TERMS, ...STILL].includes(request.headers.get("X-Terms"))) return reply(403, { error: "terms" });
  if (Number(request.headers.get("Content-Length") ?? Infinity) > LIMITS.chars) return reply(413, { error: "size" });
  const content = await request.text();
  if (content.length > LIMITS.chars) return reply(413, { error: "size" });
  if (!content.startsWith(GZIP) || content.length % 4 !== 0) return reply(400, { error: "not a trip" });
  const bytes = content.length / 4 * 3;

  const day = today();
  const [mine, all, old] = (await env.DB.batch([
    env.DB.prepare("SELECT (SELECT count(*) FROM trips WHERE folder = ?1) AS trips, (SELECT writes FROM days WHERE day = ?2 AND folder = ?1) AS writes").bind(folder, day),
    env.DB.prepare("SELECT (SELECT writes FROM days WHERE day = ?1 AND folder = '') AS writes, (SELECT folders FROM days WHERE day = ?1 AND folder = '') AS folders, (SELECT bytes FROM days WHERE day = '' AND folder = '') AS bytes").bind(day),
    env.DB.prepare("SELECT sha, bytes FROM trips WHERE folder = ?1 AND trip = ?2").bind(folder, trip),
  ])).map((r) => r.results[0]);
  const isNew = mine.trips === 0;
  if ((mine.writes ?? 0) >= LIMITS.folderDay || (!old && mine.trips >= LIMITS.folder)) return reply(429, { error: "enough for today" });
  if ((all.writes ?? 0) >= LIMITS.day || (isNew && (all.folders ?? 0) >= LIMITS.newFolders)) return reply(429, { error: "enough for today" });
  if ((all.bytes ?? 0) + bytes > LIMITS.bytes) return reply(507, { error: "full" });

  // Counted before it is sent, so that failed tries count too.
  const count = "INSERT INTO days (day, folder, writes, folders, bytes) VALUES (?1, ?2, 1, ?3, 0) ON CONFLICT (day, folder) DO UPDATE SET writes = writes + 1, folders = folders + ?3";
  await env.DB.batch([env.DB.prepare(count).bind(day, folder, 0), env.DB.prepare(count).bind(day, "", isNew ? 1 : 0)]);

  const path = pathOf(folder, trip);
  const body = { message: "Trip", content, ...(old ? { sha: old.sha } : {}) };
  let answer = await write(env, "PUT", path, body);
  if (answer.status === 422 || (old && answer.status === 409)) { // Stored earlier, but the list here missed it.
    const there = await gitHub(env, "GET", path);
    if (there.status === 200) answer = await write(env, "PUT", path, { ...body, sha: (await there.json()).sha });
  }
  if (answer.status !== 200 && answer.status !== 201) return trouble(answer);
  const sha = (await answer.json()).content?.sha;
  if (typeof sha !== "string") return trouble(answer);
  await env.DB.batch([
    env.DB.prepare("INSERT OR REPLACE INTO trips (folder, trip, sha, bytes) VALUES (?1, ?2, ?3, ?4)").bind(folder, trip, sha, bytes),
    env.DB.prepare("INSERT INTO days (day, folder, writes, folders, bytes) VALUES ('', '', 0, 0, ?1) ON CONFLICT (day, folder) DO UPDATE SET bytes = bytes + ?1").bind(bytes - (old?.bytes ?? 0)),
    env.DB.prepare("DELETE FROM days WHERE day <> '' AND day < ?1").bind(day), // Yesterday's counts are of no use.
  ]);
  return reply(200, { sha });
}

async function list(env, folder) {
  const { results } = await env.DB.prepare("SELECT trip, bytes FROM trips WHERE folder = ?1 ORDER BY trip").bind(folder).all();
  return reply(200, { folder, trips: results });
}

async function get(env, folder, trip) {
  const known = await env.DB.prepare("SELECT sha FROM trips WHERE folder = ?1 AND trip = ?2").bind(folder, trip).first();
  if (!known) return reply(404, { error: "not here" });
  const answer = await gitHub(env, "GET", pathOf(folder, trip), undefined, "application/vnd.github.raw+json");
  if (answer.status !== 200) return trouble(answer);
  return new Response(answer.body, { headers: { "Content-Type": "application/gzip", "Cache-Control": "no-store", "X-Git-Sum": known.sha } });
}

/** Written by the analysis after every new trip. Only ever the file of the folder that asks. */
async function feedback(env, folder) {
  const answer = await gitHub(env, "GET", `reports/${folder}/FEEDBACK.json`, undefined, "application/vnd.github.raw+json");
  if (answer.status === 404) return reply(404, { error: "nothing yet" });
  if (answer.status !== 200) return trouble(answer);
  return new Response(answer.body, { headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
}

async function remove(env, folder, trip) {
  const known = await env.DB.prepare("SELECT sha, bytes FROM trips WHERE folder = ?1 AND trip = ?2").bind(folder, trip).first();
  if (!known) return reply(200, { gone: true });
  const answer = await write(env, "DELETE", pathOf(folder, trip), { message: "Trip taken out by its owner", sha: known.sha });
  if (answer.status !== 200 && answer.status !== 404) return trouble(answer);
  await env.DB.batch([
    env.DB.prepare("DELETE FROM trips WHERE folder = ?1 AND trip = ?2").bind(folder, trip),
    env.DB.prepare("UPDATE days SET bytes = max(0, bytes - ?1) WHERE day = '' AND folder = ''").bind(known.bytes),
  ]);
  return reply(200, { gone: true });
}

const EMAIL = /^[A-Za-z0-9._%+-]{1,64}@(?=.{4,190}$)([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z]{2,24}$/;

/** Kept in the list first, so that no address is lost. Then a note to the project, if a mail domain is set up. Where to is a secret here, not in the app. */
async function news(request, env) {
  if (Number(request.headers.get("Content-Length") ?? Infinity) > 1000) return reply(413, { error: "size" });
  let email;
  try { email = JSON.parse(await request.text())?.email; } catch { /* Not JSON: no address. */ }
  if (typeof email !== "string" || !EMAIL.test(email)) return reply(400, { error: "address" });
  email = email.toLowerCase();
  const joins = request.method === "POST", day = today();
  if (joins) {
    const known = await env.DB.prepare("SELECT (SELECT count(*) FROM news WHERE email = ?1) AS mine, (SELECT count(*) FROM news WHERE day = ?2) AS today").bind(email, day).first();
    if (known.mine) return reply(200, { ok: true }); // The same answer as for a new one: nobody can ask who is on the list.
    if (known.today >= LIMITS.newsDay) return reply(429, { error: "enough for today" });
    await env.DB.prepare("INSERT OR IGNORE INTO news (email, day) VALUES (?1, ?2)").bind(email, day).run();
  } else {
    const { results } = await env.DB.prepare("DELETE FROM news WHERE email = ?1 RETURNING email").bind(email).all();
    if (!results.length) return reply(200, { ok: true });
  }
  if (env.MAIL && env.NEWS_TO && env.NEWS_FROM) {
    try {
      await env.MAIL.send({ from: env.NEWS_FROM, to: env.NEWS_TO, subject: joins ? "EDGE-OBD: wants updates" : "EDGE-OBD: no more updates", text: `${email}\n${day}\n` });
    } catch (e) {
      console.error("mail", e?.code); // It is in the list.
    }
  }
  return reply(200, { ok: true });
}

export default {
  async fetch(request, env) {
    try {
      const url = new URL(request.url);
      if (url.pathname === "/") return reply(200, { name: "EDGE-OBD cloud", terms: TERMS, open: !closed(env) });
      const isNews = url.pathname === "/v1/news" && (request.method === "POST" || request.method === "DELETE");
      const folder = isNews ? "news" : await folderOf(request);
      if (!folder) return reply(401, { error: "secret" });
      // The address is only used to count for a minute, at Cloudflare. It is not stored here.
      if (env.PACE && !(await env.PACE.limit({ key: request.headers.get("CF-Connecting-IP") ?? folder })).success) return reply(429, { error: "slower" });
      if (closed(env) && (request.method === "PUT" || request.method === "POST")) return reply(503, { error: "closed" });
      if (isNews) return await news(request, env);
      if (!ready(env)) return reply(503, { error: "not set up" });
      if (url.pathname === "/v1/trips" && request.method === "GET") return await list(env, folder);
      if (url.pathname === "/v1/feedback" && request.method === "GET") return await feedback(env, folder);
      const trip = url.pathname.startsWith("/v1/trips/") ? url.pathname.slice(10) : "";
      if (!TRIP.test(trip)) return reply(404, { error: "not here" });
      if (request.method === "PUT") return await put(request, env, folder, trip);
      if (request.method === "GET") return await get(env, folder, trip);
      if (request.method === "DELETE") return await remove(env, folder, trip);
      return reply(405, { error: "method" });
    } catch (e) {
      console.error(e?.message);
      return reply(503, { error: "try again later" });
    }
  },
};
