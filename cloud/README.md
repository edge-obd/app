# EDGE-OBD cloud

A small program for Cloudflare's free plan. It takes drives from phones whose owners said yes, and puts each phone's drives into its own folder in a private GitHub repository.

**State: online since 24 December 2026, new.** The tests run on a computer with stand-ins for GitHub and the database. What it promises to people is in `docs/TERMS.md`.

- `worker.js`: the program. Its first lines list every address.
- `schema.sql`: two tables. Folders and trips, and apart from them the e-mail addresses for news.
- `wrangler.toml`: settings without secrets.
- `test.mjs`: `node test.mjs`, needs Node 22 or newer.

## Switching it on

Needs a Cloudflare account and a private repository. Keys are typed by the owner, never written into a file.

1. `npx wrangler d1 create edge-obd` and put the id it prints into `wrangler.toml`.
2. `npx wrangler d1 execute edge-obd --remote --file schema.sql`
3. On GitHub: a fine-grained access key for **only** the private repository, permission "Contents: read and write".
4. `npx wrangler secret put GITHUB_KEY` and paste the key there.
5. `npx wrangler deploy`. It prints the address that goes into the app.

## The off switch

In the Cloudflare dashboard: Workers & Pages, `edge-obd`, Settings, Variables and Secrets. Change `CLOSED` from `no` to `yes` (or add it as type "Text"), then Deploy. From then on nothing new is taken from anybody. Trips stay on the phones, and people can still read and delete what they sent. Change it back to `no` to open again; the phones then send what is left by themselves.

Without a hand it stops at its limits: per phone, per day, and at 4 GB in all (`LIMITS` in `worker.js`). To stop for good, leave `CLOSED` on and the GitHub key in place: the terms promise that people can still read and delete what they sent, and that needs the key. Only if the key itself got into wrong hands, delete it at GitHub and put in a new one.

## News by e-mail

Addresses are always kept in the table `news`. To also get a mail for each one, the account needs a domain of its own, because Cloudflare sends only from such a domain and, on the free plan, only to addresses confirmed in the account.

1. In the dashboard under Email Service: add the domain, then add and confirm the address that is to receive them.
2. `npx wrangler secret put NEWS_TO` (that address) and `npx wrangler secret put NEWS_FROM` (one of the domain).
3. Take the comment signs off the last lines of `wrangler.toml` and deploy again.

Without a domain: `npx wrangler d1 execute edge-obd --remote --command "SELECT * FROM news"`
