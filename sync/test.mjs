// Checks the Lumos sync Worker without Cloudflare: Node's SQLite stands in for D1, and Stremio's API
// is answered here (session "key-u1" is account u1).
//   node sync/test.mjs
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import worker, { convertLibrary, pruneCaches } from "./worker.js";
import { seedsOf, becauseOrder, becauseRows, likeness } from "./picks.js";
import { sealStored } from "./seal.js";
import { d1 } from "./d1-sqlite.mjs";

const library = [
  { _id: "tt1", type: "movie", name: "Done Film", removed: false, temp: false, state: { timesWatched: 1, timeOffset: 0, duration: 0 } },
  { _id: "tt2", type: "movie", name: "Half Film", poster: "p", removed: true, temp: true, _mtime: "2026-11-01T00:00:00Z", state: { timeOffset: 1800000, duration: 7200000, video_id: "tt2", lastWatched: "2026-11-02T00:00:00Z" } },
  { _id: "tt3", type: "series", name: "Show", removed: false, temp: false, _ctime: "2026-10-01T00:00:00Z", state: { timeOffset: 600000, duration: 3000000, video_id: "tt3:2:4" } },
];
globalThis.fetch = async (url, init) => {
  const body = JSON.parse(init.body);
  const users = { "key-u1": "u1", "key-dad": "dad1", "key-stranger": "nobody1" };
  const ok = body.authKey in users;
  if (String(url).endsWith("/getUser")) return new Response(JSON.stringify(ok ? { result: { _id: users[body.authKey], email: body.authKey === "key-stranger" ? "New.Friend@Example.com" : undefined } } : { error: { message: "Session does not exist" } }));
  if (String(url).endsWith("/datastoreGet")) return new Response(JSON.stringify(ok ? { result: library } : { error: { message: "no" } }));
  throw new Error("unexpected fetch " + url);
};

const env = { DB: d1(), LUMOS_SETUP: "lumos-setup-phrase", LUMOS_ENTRY_KEY: "a-long-test-phrase-for-sealing" };
const failures = [];
const check = (ok, what) => { console.log(`${ok ? "  ✓" : "  ✗"} ${what}`); if (!ok) failures.push(what); };
const call = async (path, body, token) => {
  const headers = { "Content-Type": "application/json" };
  if (token) headers.Authorization = `Bearer ${token}`;
  const r = await worker.fetch(new Request(`https://sync.example${path}`, { method: "POST", headers, body: JSON.stringify(body) }), env);
  return { status: r.status, json: await r.json() };
};

// Account
check((await call("/account", { setup: "wrong", name: "iPad" })).status === 403, "wrong setup phrase: no account");
let r = await call("/account", { setup: "lumos-setup-phrase", name: "iPad" });
check(r.status === 200 && /^[0-9a-f]{64}$/.test(r.json.token) && r.json.account.startsWith("lumos:"), "setup phrase makes an account and signs the device in");
const ipad = r.json.token;
const account = r.json.account;
check(!env.DB.dump("lumos_devices").some((d) => d.token === ipad), "the device key itself isn't stored");
check((await call("/sync", {}, "f".repeat(64))).status === 401, "an unknown key can't sync");
check((await call("/sync", {})).status === 401, "no key can't sync");

// Signing in a TV with a code
r = await call("/link/start", { name: "Living room TV" });
check(r.status === 200 && /^[0-9A-Z]{4}-[0-9A-Z]{4}$/.test(r.json.code), "a new device gets a code");
const { code, poll } = r.json;
check((await call("/link/poll", { poll })).json.waiting === true, "until approved, it waits");
check((await call("/link/approve", { code })).status === 401, "approving needs a signed-in device");
check((await call("/link/approve", { code: "XXXX-XXXX" }, ipad)).status === 404, "a wrong code isn't approved");
r = await call("/link/approve", { code: code.toLowerCase().replace("-", " ") }, ipad);
check(r.status === 200 && r.json.name === "Living room TV", "the iPad approves it (typed loosely)");
r = await call("/link/poll", { poll });
check(r.status === 200 && r.json.account === account && /^[0-9a-f]{64}$/.test(r.json.token), "the TV is signed in to the same account");
const tv = r.json.token;
check((await call("/link/poll", { poll })).status === 410, "a code works once");

// Sync between them
const t0 = Date.now() - 1000;
r = await call("/sync", { since: 0, entries: [{ k: "progress:main", t: t0, v: { tt9: { at: t0, position: 60, duration: 100 } } }] }, ipad);
check(r.status === 200, "iPad sends a resume point");
r = await call("/sync", { since: 0, entries: [] }, tv);
check(r.json.entries.some((e) => e.k === "progress:main" && e.v.tt9.position === 60), "the TV gets it");
check((await call("/sync", { since: 0, entries: [{ k: "torboxKey", t: t0, v: "secret" }] }, tv)).status === 400, "keys Lumos doesn't sync are refused");
check((await call("/sync", { since: 0, entries: [{ k: "progress:main", t: t0, v: ["tt9"] }] }, tv)).status === 400, "resume points have to be titles by id");
r = await call("/sync", { since: 0, entries: [{ k: "progress:main", t: t0 + 5, v: { tt9: { at: t0 - 10, position: 5 }, tt10: { at: t0 + 5, position: 30 } } }] }, tv);
check(r.json.entries.some((e) => e.k === "progress:main" && e.v.tt9.position === 60 && e.v.tt10.position === 30), "the TV's other title is added, its older copy of the iPad's title isn't, and it gets the merged list back");
r = await call("/sync", { since: 0, entries: [] }, ipad);
const merged = r.json.entries.find((e) => e.k === "progress:main").v;
check(merged.tt9.position === 60 && merged.tt10.position === 30, "the iPad sees both titles");
r = await call("/sync", { since: 0, entries: [{ k: "settings", t: t0, v: { quality: "best" } }] }, ipad);
await call("/sync", { since: 0, entries: [{ k: "settings", t: t0 - 10, v: { quality: "low" } }] }, tv);
r = await call("/sync", { since: 0, entries: [] }, ipad);
check(r.json.entries.find((e) => e.k === "settings").v.quality === "best", "other keys: an older change doesn't replace a newer one");

// Devices
r = await call("/devices", {}, ipad);
check(r.json.devices.length === 2 && r.json.devices.some((d) => d.current && d.name === "iPad"), "devices are listed");
const tvId = r.json.devices.find((d) => d.name === "Living room TV").id;
await call("/devices/remove", { id: tvId }, ipad);
check((await call("/sync", { since: 0, entries: [] }, tv)).status === 401, "a removed device is signed out");

// Bringing Lumen and Stremio across
await env.DB.prepare("INSERT INTO entries (account, k, t, v, s) VALUES (?, ?, ?, ?, ?)").bind("u1", "viewers", 5, JSON.stringify({ list: [{ id: "main", name: "Harry" }, { id: "v2", name: "Guest" }] }), 1).run();
await env.DB.prepare("INSERT INTO entries (account, k, t, v, s) VALUES (?, ?, ?, ?, ?)").bind("u1", "libraryOwners", 5, JSON.stringify({ tt3: ["v2"] }), 1).run();
await env.DB.prepare("INSERT INTO entries (account, k, t, v, s) VALUES (?, ?, ?, ?, ?)").bind("u1", "taste:main", 5, JSON.stringify({ genres: ["Drama"] }), 1).run();
check((await call("/import/stremio", { authKey: "nope" }, ipad)).status === 401, "a bad Stremio session imports nothing");
r = await call("/import/stremio", { authKey: "key-u1" }, ipad);
check(r.status === 200 && r.json.titles === 3, "Stremio library read");
r = await call("/sync", { since: 0, entries: [] }, ipad);
const got = Object.fromEntries(r.json.entries.map((e) => [e.k, e.v]));
check(got.viewers && got.viewers.list.length === 2 && got["taste:main"], "Lumen's profiles and taste came across");
check(got["watched:main"].tt1.on && got["progress:main"].tt2.position === 1800, "Harry's watched film and half-watched film came across");
check(got["progress:main"].tt9 && got["progress:main"].tt9.position === 60, "the resume point Lumos already had is kept alongside");
check(got["progress:v2"].tt3.video === "tt3:2:4" && got["myList:v2"].tt3.on, "the series goes to the profile that owned it, with its episode");
check(!got["myList:main"].tt2, "a title only watched (never added) isn't put in My List");
check(!env.DB.dump().some((e) => e.account === account && e.k === "libraryOwners"), "libraryOwners isn't copied (it's folded in)");

// Lumos's own later changes win over the import
await call("/sync", { since: 0, entries: [{ k: "watched:main", t: Date.now(), v: { tt1: { at: Date.now(), on: false } } }] }, ipad);
await call("/import/stremio", { authKey: "key-u1" }, ipad);
r = await call("/sync", { since: 0, entries: [] }, ipad);
check(r.json.entries.find((e) => e.k === "watched:main").v.tt1.on === false, "importing again doesn't undo a change made in Lumos");

// Sign in with Stremio
check((await call("/signin/stremio", { authKey: "nope", name: "TV" })).status === 401, "Stremio sign-in: a bad Stremio session gets nothing");
r = await call("/signin/stremio", { authKey: "key-stranger", name: "TV" });
check(r.status === 403 && r.json.error.includes("new.friend@example.com"), "Stremio sign-in: an account that never used Lumen and isn't listed is turned away, with its email");
await env.DB.prepare("INSERT INTO lumos_allowed (email, at) VALUES (?, ?)").bind("new.friend@example.com", 1).run();
r = await call("/signin/stremio", { authKey: "key-stranger", name: "Their TV" });
check(r.status === 200 && r.json.created === true && r.json.account.startsWith("lumos:"), "Stremio sign-in: a listed email (any capitals) gets a new account");

// Secrets are sealed in the database, and read back whole
const secretAddons = [{ url: "https://torz.example/torbox-APIKEY123/manifest.json" }];
await call("/sync", { since: 0, entries: [{ k: "addons", t: Date.now(), v: secretAddons }] }, r.json.token);
const rowAddons = env.DB.dump().find((e) => e.account === r.json.account && e.k === "addons");
check(rowAddons && rowAddons.v.startsWith("enc1:") && !rowAddons.v.includes("APIKEY123"), "addons are stored sealed, with no key readable");
check(JSON.stringify((await call("/sync", { since: 0, entries: [] }, r.json.token)).json.entries.find((e) => e.k === "addons").v) === JSON.stringify(secretAddons), "sealed addons come back whole");
await env.DB.prepare("INSERT INTO entries (account, k, t, v, s) VALUES (?, 'iptvSources', 1, ?, 1)").bind(r.json.account, JSON.stringify([{ user: "u", pass: "PLAINPASS" }])).run();
await sealStored(env);
check(!env.DB.dump().find((e) => e.account === r.json.account && e.k === "iptvSources").v.includes("PLAINPASS"), "the cron seals what was stored plain");

r = await call("/signin/stremio", { authKey: "key-u1", name: "Bedroom TV" });
check(r.status === 200 && r.json.account === account && r.json.created === false, "Stremio sign-in: a Stremio account already brought in signs in to its Lumos account");
await env.DB.prepare("INSERT INTO entries (account, k, t, v, s) VALUES (?, ?, ?, ?, ?)").bind("dad1", "viewers", 1, JSON.stringify({ list: [{ id: "main", name: "Mark" }, { id: "vd", name: "Diane" }] }), 1).run();
r = await call("/signin/stremio", { authKey: "key-dad", name: "Dad's TV" });
check(r.status === 200 && r.json.created === true && r.json.account !== account && r.json.account.startsWith("lumos:"), "Stremio sign-in: a Lumen user with their own Stremio gets their own new account");
const dadToken = r.json.token;
const dadAccount = r.json.account;
r = await call("/sync", { since: 0, entries: [] }, dadToken);
check(r.status === 200 && r.json.entries.some((e) => e.k === "viewers" && e.v.list.some((v) => v.name === "Diane")), "Stremio sign-in: their Lumen profiles came across");
check(r.json.entries.some((e) => e.k === "progress:main" && e.v.tt2), "Stremio sign-in: their Stremio history came across");
r = await call("/signin/stremio", { authKey: "key-dad", name: "Dad's bedroom TV" });
check(r.status === 200 && r.json.account === dadAccount && r.json.created === false, "Stremio sign-in: a second TV joins the same account");

// Unit: conversion edge
const conv = convertLibrary(library, {}, []);
check(Object.keys(conv).join() === "main", "no Lumen profiles: everything goes to one profile");

// Sync chunking (> 50 keys in one request)
const bulkTime = Date.now();
const bulkEntries = Array.from({ length: 55 }, (_, i) => ({ k: `ratings:p${i}`, t: bulkTime, v: { tt1: 8 } }));
r = await call("/sync", { since: bulkTime - 1000, entries: bulkEntries }, ipad);
check(r.status === 200 && env.DB.dump().filter((e) => e.account === account && e.k.startsWith("ratings:p")).length === 55, "sync stores > 50 incoming keys across chunks");

// Cache cleanup (pruneCaches): removes expired rows, keeps fresh rows and permanent lumos_meta keys
const now = Date.now();
const day = 86400000;
await env.DB.batch([
  env.DB.prepare("INSERT OR REPLACE INTO lumos_meta (k, v) VALUES (?, ?)").bind("find:tt123", JSON.stringify({ kind: "movie", id: 1 })),
  env.DB.prepare("INSERT OR REPLACE INTO lumos_meta (k, v) VALUES (?, ?)").bind("mdblist:imdbTop250Films", "42"),
  env.DB.prepare("INSERT OR REPLACE INTO lumos_meta (k, v) VALUES (?, ?)").bind("scores:ttOld", JSON.stringify({ at: now - 20 * day, scores: [] })),
  env.DB.prepare("INSERT OR REPLACE INTO lumos_meta (k, v) VALUES (?, ?)").bind("scores:ttNew", JSON.stringify({ at: now - day, scores: [] })),
  env.DB.prepare("INSERT OR REPLACE INTO lumos_meta (k, v) VALUES (?, ?)").bind("recs:movie:1", JSON.stringify({ at: now - 40 * day, results: [] })),
  env.DB.prepare("INSERT OR REPLACE INTO lumos_meta (k, v) VALUES (?, ?)").bind("recs:movie:2", JSON.stringify({ at: now - 2 * day, results: [] })),
  env.DB.prepare("INSERT OR REPLACE INTO lumos_titleart (imdb, poster, background, logo, ok, at) VALUES (?, '', '', '', 1, ?)").bind("ttArtOld", now - 70 * day),
  env.DB.prepare("INSERT OR REPLACE INTO lumos_titleart (imdb, poster, background, logo, ok, at) VALUES (?, '', '', '', 1, ?)").bind("ttArtNew", now - 5 * day),
  env.DB.prepare("INSERT OR REPLACE INTO lumos_facts (imdb, facts, at) VALUES (?, 'null', ?)").bind("ttFactOld", now - 10 * day),
  env.DB.prepare("INSERT OR REPLACE INTO lumos_facts (imdb, facts, at) VALUES (?, 'null', ?)").bind("ttFactNew", now - day),
]);
await pruneCaches(env, now);
const metaKeys = new Set(env.DB.dump("lumos_meta").map((x) => x.k));
const artKeys = new Set(env.DB.dump("lumos_titleart").map((x) => x.imdb));
const factKeys = new Set(env.DB.dump("lumos_facts").map((x) => x.imdb));
check(metaKeys.has("find:tt123") && metaKeys.has("mdblist:imdbTop250Films"), "pruneCaches keeps permanent lumos_meta keys");
check(!metaKeys.has("scores:ttOld") && metaKeys.has("scores:ttNew"), "pruneCaches prunes expired scores and keeps fresh ones");
check(!metaKeys.has("recs:movie:1") && metaKeys.has("recs:movie:2"), "pruneCaches prunes expired recs and keeps fresh ones");
check(!artKeys.has("ttArtOld") && artKeys.has("ttArtNew"), "pruneCaches prunes expired lumos_titleart and keeps fresh ones");
check(!factKeys.has("ttFactOld") && factKeys.has("ttFactNew"), "pruneCaches prunes expired lumos_facts and keeps fresh ones");

// Picks: Because rows are varied, and the Library counts as taste
{
  const mk = (id, weight, genres, year) => ({ id, weight, genres, year, how: "watched", name: id });
  const seeds = [mk("ttGlad", 3, [28, 18, 12], 2000), mk("ttOdy", 2.9, [28, 18, 12], 2026), mk("ttSit", 2.5, [35], 2010), mk("ttDoc", 2.4, [53, 9648], 2015), mk("ttCar", 2.2, [16, 10751], 2019)];
  check(likeness(seeds[0], seeds[1]) > likeness(seeds[0], seeds[2]), "picks: two epics are more alike than an epic and a sitcom");
  for (const day of [20400, 20401, 20402, 20403]) {
    const o = becauseOrder(seeds, day).map((s) => s.id);
    const g = o.indexOf("ttGlad"), y = o.indexOf("ttOdy");
    check(Math.abs(g - y) > 1, `picks: Gladiator and The Odyssey aren't next to each other (day ${day}: ${o.join(" ")})`);
  }
  check(new Set([20400, 20401, 20402, 20403, 20404, 20405].map((d) => becauseOrder(seeds, d).map((s) => s.id).join())).size > 1, "picks: the order changes from day to day");
  check(becauseOrder(seeds, 20400).map((s) => s.id).join() === becauseOrder(seeds, 20400).map((s) => s.id).join(), "picks: and is the same all day");
  // every candidate points to every seed, as TMDB's lists overlap
  const ranked = Array.from({ length: 40 }, (_, i) => ({ tt: `ttC${i}`, seeds: seeds.map((s) => s.id) }));
  const rows = becauseRows(seeds, ranked, 20400, ranked.slice(0, 10).map((c) => c.tt));
  const all = rows.flatMap((r) => r.items.map((c) => c.tt));
  check(rows.length >= 2 && all.length === new Set(all).size, "picks: no title is in more than one Because row");
  check(!all.some((id) => Number(id.slice(3)) < 10), "picks: Top Picks' first ten aren't repeated in a Because row");
  const now = Date.now();
  const data = { watched: { tt111: { on: true, at: now } }, myList: { tt222: { on: true, at: now, type: "movie", name: "Saved One" }, tt333: { on: false, at: now } } };
  const sd = seedsOf(data, now);
  const w = sd.find((s) => s.id === "tt111"), sv = sd.find((s) => s.id === "tt222");
  check(sv && sv.how === "saved" && sv.name === "Saved One" && w.weight > sv.weight, "picks: a saved title is a lighter seed than a watched one");
  check(!sd.some((s) => s.id === "tt333"), "picks: a title taken out of the Library isn't a seed");
}

// EXPLAIN QUERY PLAN on lumos_titleart & lumos_facts + scheduled() 24h gating
{
  const raw = new DatabaseSync(":memory:");
  raw.exec(readFileSync(new URL("./schema.sql", import.meta.url), "utf8"));
  const queries = [];
  const stmt = (sql, args = []) => ({
    bind: (...values) => stmt(sql, values),
    async all() {
      queries.push({ sql, args });
      return { results: raw.prepare(sql).all(...args) };
    },
    async run() {
      queries.push({ sql, args });
      raw.prepare(sql).run(...args);
      return { success: true };
    },
    _run() {
      queries.push({ sql, args });
      raw.prepare(sql).run(...args);
    },
  });
  const schedDb = {
    prepare: (sql) => stmt(sql),
    async batch(list) {
      raw.exec("BEGIN");
      try {
        for (const s of list) s._run();
        raw.exec("COMMIT");
      } catch (err) {
        raw.exec("ROLLBACK");
        throw err;
      }
      return list.map(() => ({ success: true }));
    },
  };
  const schedEnv = { DB: schedDb, LUMOS_ENTRY_KEY: "a-long-test-phrase-for-sealing" };
  const t0 = Date.now();
  await schedDb.batch([
    schedDb.prepare("INSERT INTO entries (account, k, t, v, s) VALUES (?, 'iptvSources', 1, ?, 1)").bind("acc1", JSON.stringify([{ user: "u", pass: "PLAIN1" }])),
    schedDb.prepare("INSERT INTO lumos_meta (k, v) VALUES (?, ?)").bind("scores:ttOld", JSON.stringify({ at: t0 - 20 * day, scores: [] })),
    schedDb.prepare("INSERT INTO lumos_meta (k, v) VALUES (?, ?)").bind("iptv:pres:acc1:src1", JSON.stringify({ dev1: { at: t0 - 10 * 60_000, deviceName: "TV" } })),
    schedDb.prepare("INSERT INTO lumos_titleart (imdb, poster, background, logo, ok, at) VALUES (?, '', '', '', 1, ?)").bind("ttArtOld", t0 - 70 * day),
    schedDb.prepare("INSERT INTO lumos_facts (imdb, facts, at) VALUES (?, 'null', ?)").bind("ttFactOld", t0 - 10 * day),
  ]);

  const runScheduled = async (at) => {
    const pending = [];
    await worker.scheduled({ scheduledTime: at }, schedEnv, { waitUntil: (p) => pending.push(p) });
    await Promise.all(pending);
  };

  queries.length = 0;
  await runScheduled(t0);
  const artDel = queries.find((q) => q.sql.includes("DELETE FROM lumos_titleart"));
  const factsDel = queries.find((q) => q.sql.includes("DELETE FROM lumos_facts"));
  const artPlan = artDel ? raw.prepare(`EXPLAIN QUERY PLAN ${artDel.sql}`).all(...artDel.args).map((r) => r.detail).join(" | ") : "";
  const factsPlan = factsDel ? raw.prepare(`EXPLAIN QUERY PLAN ${factsDel.sql}`).all(...factsDel.args).map((r) => r.detail).join(" | ") : "";
  check(
    /SEARCH lumos_titleart USING INDEX lumos_titleart_at/.test(artPlan) &&
      !/\bSCAN lumos_titleart\b/.test(artPlan) &&
      /SEARCH lumos_facts USING INDEX lumos_facts_at/.test(factsPlan) &&
      !/\bSCAN lumos_facts\b/.test(factsPlan),
    "EXPLAIN QUERY PLAN: lumos_titleart and lumos_facts prunes use _at indexes without full table scan"
  );

  const sealed1 = raw.prepare("SELECT v FROM entries WHERE account = 'acc1' AND k = 'iptvSources'").get()?.v;
  const metaAfter1 = new Map(raw.prepare("SELECT k, v FROM lumos_meta").all().map((r) => [r.k, r.v]));
  check(
    sealed1?.startsWith("enc1:") &&
      !metaAfter1.has("scores:ttOld") &&
      !metaAfter1.has("iptv:pres:acc1:src1") &&
      !raw.prepare("SELECT 1 FROM lumos_titleart WHERE imdb = 'ttArtOld'").get() &&
      !raw.prepare("SELECT 1 FROM lumos_facts WHERE imdb = 'ttFactOld'").get() &&
      metaAfter1.get("cron:seal:last") === String(t0) &&
      metaAfter1.get("cron:prune:last") === String(t0),
    "scheduled() runs sealStored, pruneCaches, and pruneIptvPresence on first tick and records cron timestamps"
  );

  const t1 = t0 + 15 * 60_000;
  await schedDb.batch([
    schedDb.prepare("INSERT INTO entries (account, k, t, v, s) VALUES (?, 'addons', 1, ?, 1)").bind("acc1", JSON.stringify([{ url: "PLAIN2" }])),
    schedDb.prepare("INSERT INTO lumos_meta (k, v) VALUES (?, ?)").bind("scores:ttOld2", JSON.stringify({ at: t1 - 20 * day, scores: [] })),
    schedDb.prepare("INSERT INTO lumos_meta (k, v) VALUES (?, ?)").bind("iptv:pres:acc1:src2", JSON.stringify({ dev1: { at: t1 - 6 * 60_000, deviceName: "TV" } })),
    schedDb.prepare("INSERT INTO lumos_titleart (imdb, poster, background, logo, ok, at) VALUES (?, '', '', '', 1, ?)").bind("ttArtOld2", t1 - 70 * day),
    schedDb.prepare("INSERT INTO lumos_facts (imdb, facts, at) VALUES (?, 'null', ?)").bind("ttFactOld2", t1 - 10 * day),
  ]);

  queries.length = 0;
  await runScheduled(t1);
  const plainAddons = raw.prepare("SELECT v FROM entries WHERE account = 'acc1' AND k = 'addons'").get()?.v;
  const ranSealSql = queries.some((q) => q.sql.includes("FROM entries"));
  const ranPruneSql = queries.some((q) => q.sql.includes("DELETE FROM lumos_titleart") || q.sql.includes("DELETE FROM lumos_facts"));
  check(
    plainAddons?.includes("PLAIN2") &&
      !ranSealSql &&
      !ranPruneSql &&
      Boolean(raw.prepare("SELECT 1 FROM lumos_meta WHERE k = 'scores:ttOld2'").get()) &&
      Boolean(raw.prepare("SELECT 1 FROM lumos_titleart WHERE imdb = 'ttArtOld2'").get()) &&
      Boolean(raw.prepare("SELECT 1 FROM lumos_facts WHERE imdb = 'ttFactOld2'").get()) &&
      !raw.prepare("SELECT 1 FROM lumos_meta WHERE k = 'iptv:pres:acc1:src2'").get(),
    "scheduled() skips sealStored and pruneCaches on 15m tick while still running pruneIptvPresence"
  );

  const t2 = t0 + day;
  await runScheduled(t2);
  const sealedAddons = raw.prepare("SELECT v FROM entries WHERE account = 'acc1' AND k = 'addons'").get()?.v;
  check(
    sealedAddons?.startsWith("enc1:") &&
      !raw.prepare("SELECT 1 FROM lumos_meta WHERE k = 'scores:ttOld2'").get() &&
      !raw.prepare("SELECT 1 FROM lumos_titleart WHERE imdb = 'ttArtOld2'").get() &&
      !raw.prepare("SELECT 1 FROM lumos_facts WHERE imdb = 'ttFactOld2'").get() &&
      raw.prepare("SELECT v FROM lumos_meta WHERE k = 'cron:seal:last'").get()?.v === String(t2) &&
      raw.prepare("SELECT v FROM lumos_meta WHERE k = 'cron:prune:last'").get()?.v === String(t2),
    "scheduled() runs sealStored and pruneCaches again after 24h"
  );
}

console.log(failures.length ? `\n${failures.length} failed` : "\nall passed");
process.exit(failures.length ? 1 : 0);
