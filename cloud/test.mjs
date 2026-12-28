// node test.mjs    Runs the cloud on this computer, with stand-ins for GitHub and the database. Nothing goes out.
import { DatabaseSync } from "node:sqlite";
import { createHash, randomBytes } from "node:crypto";
import { gunzipSync, gzipSync } from "node:zlib";
import { readFileSync } from "node:fs";
import assert from "node:assert/strict";
import worker, { LIMITS, TERMS } from "./worker.js";

function database() {
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("./schema.sql", import.meta.url), "utf8"));
  const prepare = (sql, values = []) => ({
    bind: (...v) => { assert.ok(!v.includes(undefined), "D1 takes no undefined"); return prepare(sql, v); },
    run: () => ({ results: db.prepare(sql).all(Object.fromEntries(values.map((v, i) => [i + 1, v]))).map((r) => ({ ...r })) }),
    async all() { return this.run(); },
    async first() { return this.run().results[0] ?? null; },
  });
  return { raw: db, prepare, async batch(list) { db.exec("BEGIN"); try { const r = list.map((s) => s.run()); db.exec("COMMIT"); return r; } catch (e) { db.exec("ROLLBACK"); throw e; } } };
}

/** As GitHub's documentation describes "repository contents". */
const git = { files: new Map(), asked: [], next: [] };
const gitSum = (b) => createHash("sha1").update(`blob ${b.length}\0`).update(b).digest("hex");
globalThis.fetch = async (url, { method, body, headers }) => {
  const path = /^https:\/\/api\.github\.com\/repos\/edge-obd\/receiver\/contents\/(.+)$/.exec(url)?.[1];
  assert.ok(path, "only ever this one repository: " + url);
  assert.equal(headers.Authorization, "Bearer " + env.GITHUB_KEY);
  git.asked.push(method + " " + path);
  const planned = git.next.shift();
  if (planned) return new Response(JSON.stringify({ message: "secret name edge-obd/receiver" }), { status: planned });
  const old = git.files.get(path), given = body && JSON.parse(body);
  if (method === "GET") return !old ? new Response("{}", { status: 404 }) : headers.Accept.includes("raw") ? new Response(old) : Response.json({ sha: gitSum(old) });
  if (old && !given.sha) return new Response("{}", { status: 422 });
  if (old && given.sha !== gitSum(old)) return new Response("{}", { status: 409 });
  if (method === "DELETE") { git.files.delete(path); return Response.json({ content: null }); }
  assert.match(given.content, /^[A-Za-z0-9+/]+=*$/);
  const file = Buffer.from(given.content, "base64");
  git.files.set(path, file);
  return Response.json({ content: { sha: gitSum(file) } }, { status: old ? 200 : 201 });
};

let env;
const fresh = () => { env = { GITHUB_KEY: "stand-in-key-for-tests", REPOSITORY: "edge-obd/receiver", DB: database(), WAIT_MS: 1 }; git.files.clear(); git.asked = []; git.next = []; };
const phone = () => randomBytes(32).toString("base64url");
const A = phone(), B = phone();
const nameOf = () => `edge-2027-01-15-${randomBytes(8).toString("hex")}`;
const ask = (path, { method = "GET", as = A, body, headers = {} } = {}) => worker.fetch(new Request("https://cloud.test" + path, { method, body, headers: { Authorization: "Bearer " + as, ...headers } }), env);
const send = (trip, raw, { as, terms = TERMS, text = gzipSync(raw).toString("base64") } = {}) =>
  ask("/v1/trips/" + trip, { method: "PUT", as, body: text, headers: { "X-Terms": terms, "Content-Length": String(text.length) } });
const mine = async (as) => (await (await ask("/v1/trips", { as })).json()).trips.map((t) => t.trip);

const tests = {
  async "a trip comes back as it was sent"() {
    const trip = nameOf(), raw = Buffer.from("{}\nTime (s),RPM\n0,800\n"), packed = gzipSync(raw);
    const answer = await send(trip, raw, { text: packed.toString("base64") });
    assert.equal(answer.status, 200);
    assert.equal((await answer.json()).sha, gitSum(packed));
    assert.deepEqual(await mine(), [trip]);
    const back = await ask("/v1/trips/" + trip);
    assert.ok(gunzipSync(Buffer.from(await back.arrayBuffer())).equals(raw));
  },
  async "nobody sees another one's folder"() {
    const trip = nameOf();
    await send(trip, "a");
    assert.deepEqual(await mine(B), []);
    assert.equal((await ask("/v1/trips/" + trip, { as: B })).status, 404);
    assert.equal((await ask("/v1/trips/" + trip, { as: B, method: "DELETE" })).status, 200);
    assert.deepEqual(await mine(), [trip], "still there");
    await send(trip, "b", { as: B });
    assert.equal(git.files.size, 2, "the same name in two folders is two trips");
  },
  async "nothing without a proper secret"() {
    for (const as of ["", "short", A + "x", A.slice(1), "undefined"]) assert.equal((await send(nameOf(), "a", { as })).status, as === "" ? 401 : 401);
    assert.equal(git.asked.length, 0);
  },
  async "the secret is stored nowhere"() {
    await send(nameOf(), "a");
    const all = JSON.stringify([env.DB.raw.prepare("SELECT * FROM trips").all(), env.DB.raw.prepare("SELECT * FROM days").all(), git.asked]);
    assert.ok(!all.includes(A) && !all.includes(createHash("sha256").update(A).digest("hex")));
  },
  async "nothing without a yes to these terms"() {
    for (const terms of ["", "0", "3"]) assert.equal((await send(nameOf(), "a", { terms })).status, 403);
    assert.equal(git.asked.length, 0);
    for (const terms of ["1", TERMS]) assert.ok((await send(nameOf(), "a" + terms, { terms })).status < 300, "terms " + terms);
  },
  async "names cannot lead elsewhere"() {
    for (const bad of ["../x", "edge-2027-01-15-..%2F..%2Fx", "edge-2027-13-01-0123456789abcdef", "Edge-2027-01-01-0123456789abcdef", "edge-2027-01-01-0123456789abcdef.gz", ""]) assert.equal((await send(bad, "a")).status, 404, bad);
    assert.equal(git.asked.length, 0);
  },
  async "only packed files of a sensible size"() {
    assert.equal((await send(nameOf(), "", { text: "aGVsbG8=" })).status, 400);
    assert.equal((await send(nameOf(), "", { text: "H4sIx" })).status, 400);
    assert.equal((await send(nameOf(), "", { text: "H4sI" + "A".repeat(LIMITS.chars) })).status, 413);
    assert.equal(git.asked.length, 0);
  },
  async "text that is not base64 cannot change the request"() {
    git.next = [422, 404];
    assert.equal((await send(nameOf(), "", { text: 'H4sI","branch":"other","x":"abc'.padEnd(32, "x") })).status, 503);
  },
  async "sending again replaces, it does not double"() {
    const trip = nameOf();
    await send(trip, "a");
    assert.equal((await send(trip, "bb")).status, 200);
    assert.equal(git.files.size, 1);
    assert.deepEqual(await mine(), [trip]);
    env.DB.raw.exec("DELETE FROM trips"); // As if the database had failed after GitHub took it.
    assert.equal((await send(trip, "ccc")).status, 200);
    assert.deepEqual(await mine(), [trip]);
  },
  async "two phones at once"() {
    git.next = [409, 409];
    assert.equal((await send(nameOf(), "a")).status, 200);
    git.next = [409, 409, 409];
    assert.equal((await send(nameOf(), "a")).status, 503);
  },
  async "GitHub in trouble is not passed on"() {
    for (const status of [401, 403, 404, 429, 500, 301]) {
      git.next = [status];
      const answer = await send(nameOf(), "a");
      assert.equal(answer.status, 503);
      assert.ok(!(await answer.text()).includes("receiver"));
    }
    assert.deepEqual(await mine(), []);
  },
  async "deleting takes it out"() {
    const trip = nameOf();
    await send(trip, "a");
    assert.equal((await ask("/v1/trips/" + trip, { method: "DELETE" })).status, 200);
    assert.equal(git.files.size, 0);
    assert.deepEqual(await mine(), []);
    assert.equal((await ask("/v1/trips/" + trip, { method: "DELETE" })).status, 200, "twice is fine");
    assert.equal(env.DB.raw.prepare("SELECT bytes FROM days WHERE day = '' AND folder = ''").get().bytes, 0);
  },
  async "one phone and everybody have a limit"() {
    const set = (day, folder, writes, folders, bytes) => env.DB.raw.prepare("INSERT OR REPLACE INTO days VALUES (?, ?, ?, ?, ?)").run(day, folder, writes, folders, bytes);
    const day = new Date().toISOString().slice(0, 10);
    for (let i = 0; i < LIMITS.folderDay; i++) assert.equal((await send(nameOf(), "a")).status, 200);
    assert.equal((await send(nameOf(), "a")).status, 429);
    assert.equal((await send(nameOf(), "a", { as: B })).status, 200, "others go on");
    set(day, "", 100, LIMITS.newFolders, 0);
    assert.equal((await send(nameOf(), "a", { as: phone() })).status, 429, "too many new ones");
    assert.equal((await send(nameOf(), "a", { as: B })).status, 200, "known ones go on");
    set(day, "", LIMITS.day, 0, 0);
    assert.equal((await send(nameOf(), "a", { as: B })).status, 429);
    set(day, "", 0, 0, 0);
    set("", "", 0, 0, LIMITS.bytes);
    assert.equal((await send(nameOf(), "a", { as: B })).status, 507);
  },
  async "too fast"() {
    env.PACE = { limit: async ({ key }) => ({ success: key !== "192.0.2.1" }) };
    assert.equal((await ask("/v1/trips", { headers: { "CF-Connecting-IP": "192.0.2.1" } })).status, 429);
    assert.equal((await ask("/v1/trips", { headers: { "CF-Connecting-IP": "192.0.2.2" } })).status, 200);
  },
  async "not set up lets nobody in"() {
    for (const change of [{ GITHUB_KEY: undefined }, { GITHUB_KEY: "" }, { REPOSITORY: "x" }, { REPOSITORY: undefined }]) {
      const old = env;
      env = { ...env, ...change };
      assert.equal((await send(nameOf(), "a")).status, 503);
      env = old;
    }
    assert.equal(git.asked.length, 0);
  },
  async "the off switch takes nothing new, but reading and deleting go on"() {
    const name = nameOf(), old = env;
    assert.equal((await send(name, "a")).status, 200);
    const before = git.asked.length;
    env = { ...old, CLOSED: "yes" };
    const no = await send(nameOf(), "a");
    assert.equal(no.status, 503);
    assert.deepEqual(await no.json(), { error: "closed" });
    assert.equal(git.asked.length, before, "GitHub was asked");
    assert.equal((await (await ask("/")).json()).open, false);
    assert.equal((await ask("/v1/trips")).status, 200);
    assert.equal((await ask(`/v1/trips/${name}`)).status, 200);
    assert.equal((await ask(`/v1/trips/${name}`, { method: "DELETE" })).status, 200);
    env = { ...old, CLOSED: "no" };
    assert.equal((await send(name, "a")).status, 200);
    assert.equal((await (await ask("/")).json()).open, true);
    env = old;
  },
  async "an address for news is kept once, and mailed when that is set up"() {
    const post = (email, method = "POST") => { const body = JSON.stringify({ email }); return worker.fetch(new Request("https://cloud.test/v1/news", { method, body, headers: { "Content-Length": String(body.length) } }), env); };
    const kept = () => env.DB.raw.prepare("SELECT email FROM news").all().map((r) => r.email);
    assert.equal((await post("Someone@Example.invalid")).status, 200);
    assert.equal((await post("someone@example.invalid")).status, 200);
    assert.deepEqual(kept(), ["someone@example.invalid"]);
    for (const bad of ["", "x", "a@b", "a@b.c", "a b@example.invalid", "a@example.invalid\nBcc: b@example.invalid", "a@example.invalid,b@example.invalid", "<a@example.invalid>", null, 5, ["a@example.invalid"], "a@" + "x".repeat(300) + ".org"]) assert.equal((await post(bad)).status, 400, String(bad));
    const sent = [];
    Object.assign(env, { NEWS_FROM: "app@example.invalid", NEWS_TO: "owner@example.invalid", MAIL: { send: async (m) => { sent.push(m); if (sent.length === 2) throw new Error("no"); } } });
    assert.equal((await post("two@example.invalid")).status, 200);
    assert.equal((await post("three@example.invalid")).status, 200, "a failed mail does not lose the address");
    assert.equal(sent[0].to, "owner@example.invalid");
    assert.match(sent[0].text, /^two@example\.invalid\n/);
    assert.ok(kept().includes("three@example.invalid"));
    assert.equal((await post("two@example.invalid", "DELETE")).status, 200);
    assert.ok(!kept().includes("two@example.invalid"));
    assert.equal(sent.length, 3);
    for (let i = 0; i < LIMITS.newsDay; i++) await post(`p${i}@example.invalid`);
    assert.equal((await post("late@example.invalid")).status, 429);
    assert.equal(git.asked.length, 0);
  },
  async "the analysis comes back only to its own phone"() {
    const trip = nameOf(); await send(trip, "{}\n");
    const folder = [...git.files.keys()][0].split("/")[1];
    assert.equal((await ask("/v1/feedback")).status, 404, "nothing yet");
    git.files.set(`reports/${folder}/FEEDBACK.json`, Buffer.from('{"format":1}'));
    const answer = await ask("/v1/feedback");
    assert.equal(answer.status, 200);
    assert.deepEqual(await answer.json(), { format: 1 });
    assert.equal((await ask("/v1/feedback", { as: B })).status, 404, "another phone sees nothing of it");
    assert.equal((await ask("/v1/feedback", { method: "PUT", body: "{}" })).status, 404);
    env.CLOSED = "yes";
    assert.equal((await ask("/v1/feedback")).status, 200, "reading works while closed");
    delete env.CLOSED; git.next = [500];
    const text = await (async () => { const a = await ask("/v1/feedback"); assert.equal(a.status, 503); return a.text(); })();
    assert.ok(!text.includes("receiver"));
  },
  async "a large trip is quick"() {
    const text = gzipSync(randomBytes(1_480_000)).toString("base64");
    const before = process.cpuUsage();
    assert.equal((await send(nameOf(), "", { text })).status, 200);
    const spent = process.cpuUsage(before);
    console.log(`     1.5 MB: ${((spent.user + spent.system) / 1000).toFixed(0)} ms on this computer, stand-ins included. Not measured at Cloudflare.`);
  },
};

console.error = () => {}; // The expected failures.
let bad = 0;
for (const [name, test] of Object.entries(tests)) {
  fresh();
  try { await test(); console.log("ok   " + name); } catch (e) { bad++; console.log("FAIL " + name + "\n" + e.stack); }
}
console.log(`${Object.keys(tests).length} tests, ${bad} failed`);
process.exit(bad ? 1 : 0);
