// Checks accounts.js through the Worker, with TorBox and AIOStreams answered here:  node sync/test-accounts.mjs
import worker from "./worker.js";
import { d1 } from "./d1-sqlite.mjs";

const TEMPLATE = { uuid: "tmpl", trusted: true, addonName: "Harry's", services: [{ id: "torbox", enabled: false, credentials: { apiKey: "HARRYS-OWN-KEY" } }, { id: "realdebrid", enabled: true, credentials: { apiKey: "HARRYS-RD" } }], presets: [{ type: "torz" }] };
const users = new Map([["tmpl", { password: "tmpl-pass", config: TEMPLATE }]]);
let stremioAsked = 0, next = 1, down = false;
globalThis.fetch = async (url, init = {}) => {
  const json = (status, o) => new Response(JSON.stringify(o), { status });
  const auth = init.headers?.Authorization || "";
  if (String(url).startsWith("https://api.torbox.app/")) return json(auth === "Bearer good-key-0123456789" || auth === "Bearer other-key-0123456789" ? 200 : 403, {});
  if (String(url) === "https://api.strem.io/api/login") {
    stremioAsked++;
    const b = JSON.parse(init.body);
    return json(200, b.email === "mark@example.com" && b.password === "stremio pass" ? { result: { authKey: "k", user: { _id: "stremio-mark" } } } : { error: { message: "no" } });
  }
  if (String(url) === "https://api.strem.io/api/getUser") return json(200, { result: { _id: "stremio-alex", email: "Alex@Example.com" } });
  if (String(url) === "https://api.strem.io/api/datastoreGet") return json(200, { result: [] });
  if (!String(url).startsWith("https://aio.example/api/v1/user")) throw new Error("unexpected fetch " + url);
  if (down) throw new Error("down");
  const body = init.body ? JSON.parse(init.body) : null;
  if (init.method === "POST") { const uuid = `u${next++}`; users.set(uuid, body); return json(201, { success: true, data: { uuid, encryptedPassword: "enc+" + uuid } }); }
  const [uuid, password] = atob(auth.slice(6)).split(":");
  if (users.get(uuid)?.password !== password) return json(401, { success: false, error: { message: "Invalid UUID or password" } });
  if (init.method === "PUT") { users.get(uuid).config = body.config; return json(200, { success: true, data: { uuid } }); }
  return json(200, { success: true, data: { userData: users.get(uuid).config } });
};

const env = { DB: d1(), LUMOS_SETUP: "lumos-setup-phrase", LUMOS_ENTRY_KEY: "a-long-test-phrase-for-sealing" };
const failures = [];
const check = (ok, what) => { console.log(`${ok ? "  ✓" : "  ✗"} ${what}`); if (!ok) failures.push(what); };
const call = async (path, body, token) => {
  const headers = { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) };
  const r = await worker.fetch(new Request(`https://sync.example${path}`, { method: "POST", headers, body: JSON.stringify(body) }), env);
  return { status: r.status, json: await r.json() };
};

const harry = (await call("/account", { setup: "lumos-setup-phrase", name: "iPhone" })).json;
env.LUMOS_OWNER = harry.account;
check((await call("/account/me", {}, harry.token)).json.owner === true, "the owner is told so");

// Asking for an account
check((await call("/account/create", { email: "nope", password: "long enough" })).status === 400, "an email is needed");
check((await call("/account/create", { email: "a@b.co", password: "short" })).status === 400, "a short password is refused");
let r = await call("/account/create", { email: " Friend@Example.com", password: "correct horse", name: "Sam", device: "Pixel" });
const friend = r.json;
check(r.status === 200 && r.json.status === "waiting", "a new account waits");
check((await call("/sync", { since: 0, entries: [] }, friend.token)).status === 403, "waiting: can't sync");
check((await call("/lists", {}, friend.token)).status === 403, "waiting: nothing else either");
check((await call("/link/approve", { code: "AAAA-AAAA" }, friend.token)).status === 403, "waiting: can't let a device in");
check((await call("/account/me", {}, friend.token)).json.status === "waiting", "waiting: can ask whether it's in yet");
check((await call("/account/create", { email: "friend@example.com", password: "another one" })).status === 409, "one account per email");
check(!JSON.stringify(env.DB.dump("lumos_people")).includes("correct horse"), "the password itself isn't stored");
check((await call("/account/signin", { email: "friend@example.com", password: "wrong" })).status === 401, "a wrong password is refused");
check((await call("/account/signin", { email: "nobody@example.com", password: "wrong" })).status === 401, "so is an unknown email, the same way");

// Manage Accounts
for (const p of ["/admin/accounts", "/admin/accounts/set", "/admin/accounts/reset", "/admin/accounts/share", "/admin/streams"]) check((await call(p, { account: friend.account, status: "ok" }, friend.token)).status === 403, `${p}: not while waiting`);
r = await call("/admin/accounts", {}, harry.token);
check(r.json.waiting === 1 && r.json.accounts[0].email === "friend@example.com" && r.json.accounts[0].name === "Sam" && !("password" in r.json.accounts[0]), "the owner sees who's waiting first, no passwords");
check((await call("/admin/accounts/set", { account: friend.account, status: "ok" }, harry.token)).status === 200, "the owner approves");
check((await call("/sync", { since: 0, entries: [] }, friend.token)).status === 200, "then the same device is in");
for (const p of ["/admin/accounts", "/admin/accounts/set", "/admin/accounts/reset", "/admin/accounts/share", "/admin/streams"]) check((await call(p, { account: friend.account }, friend.token)).status === 404, `${p}: only the owner`);
check((await call("/admin/accounts/set", { account: friend.account, status: "declined" }, harry.token)).status === 400, "an account in use can't be declined away");
check((await call("/admin/accounts/set", { account: harry.account, status: "blocked" }, harry.token)).status === 400, "the owner can't lock themselves out");
await call("/admin/accounts/set", { account: friend.account, status: "blocked" }, harry.token);
check((await call("/sync", { since: 0, entries: [] }, friend.token)).status === 403, "blocked: out at once");
check((await call("/account/signin", { email: "friend@example.com", password: "correct horse" })).status === 403, "blocked: can't sign in again");
await call("/admin/accounts/set", { account: friend.account, status: "ok" }, harry.token);
r = await call("/admin/accounts/reset", { account: friend.account }, harry.token);
check((await call("/account/signin", { email: "friend@example.com", password: r.json.password })).status === 200, "a reset password works");
check((await call("/account/password", { old: "wrong", new: "brand new one" }, friend.token)).status === 403, "changing it needs the current one");
check((await call("/account/password", { old: r.json.password, new: "brand new one" }, friend.token)).status === 200 && (await call("/account/signin", { email: "friend@example.com", password: "brand new one" })).status === 200, "and then the new one works");
r = await call("/account/create", { email: "stranger@example.com", password: "let me in now" });
await call("/admin/accounts/set", { account: r.json.account, status: "declined" }, harry.token);
check((await call("/account/me", {}, r.json.token)).status === 401, "declined: gone");

// AIOStreams
r = await call("/streams/setup", { key: "good-key-0123456789" }, friend.token);
check(r.status === 503 && !/AIOStreams|Manage/.test(JSON.stringify(r.json)), "no template yet: says so, without naming AIOStreams to a friend");
check(/AIOStreams/.test(JSON.stringify((await call("/streams/setup", { key: "good-key-0123456789" }, harry.token)).json)), "the owner is told what's missing");
check((await call("/admin/streams", { url: "http://aio.example", uuid: "tmpl", password: "tmpl-pass" }, harry.token)).status === 400, "https only");
check((await call("/admin/streams", { url: "https://aio.example", uuid: "tmpl", password: "bad" }, harry.token)).status === 400, "a wrong template password isn't kept");
r = await call("/admin/streams", { url: "https://aio.example/stremio/configure", uuid: "tmpl", password: "tmpl-pass" }, harry.token);
check(r.json.set && r.json.url === "https://aio.example", "the template is checked and kept");
check(!JSON.stringify((await call("/admin/streams", {}, harry.token)).json).includes("tmpl-pass"), "its password is never sent back");
check((await call("/admin/streams", { url: "https://other.example", uuid: "tmpl" }, harry.token)).status === 400, "nor sent to a different server");
check((await call("/streams/setup", { key: "bad-key-01234567890" }, friend.token)).status === 400, "a key TorBox doesn't know is refused");
const addons = async () => (await call("/sync", { since: 0, entries: [] }, friend.token)).json.entries.find((e) => e.k === "addons")?.v;
await call("/sync", { since: 0, entries: [{ k: "addons", t: Date.now() + 60000, v: ["https://mine.example/manifest.json"] }] }, friend.token);
r = await call("/streams/setup", { key: "good-key-0123456789" }, friend.token);
const U1 = "https://aio.example/stremio/u1/enc%2Bu1/manifest.json";
check(r.status === 200 && JSON.stringify(await addons()) === JSON.stringify([U1, "https://mine.example/manifest.json"]), "one key in: the link is in their addons, their own kept");
const made = users.get("u1").config;
check(!JSON.stringify(made).includes("HARRYS") && !made.uuid && !made.trusted && made.services.length === 1 && made.services[0].enabled && made.services[0].credentials.apiKey === "good-key-0123456789", "their copy has their key and none of the owner's");
check(made.presets.length === 1 && made.addonName === "Harry's", "and the template's addons");
await call("/streams/setup", { key: "other-key-0123456789" }, friend.token);
check((await addons()).length === 2 && users.get("u1").config.services[0].credentials.apiKey === "other-key-0123456789" && users.size === 2, "a new key keeps the same link");
users.delete("u1");
r = await call("/streams/start", {}, friend.token);
check(r.json.path === `/torbox?code=${r.json.code}`, "a TV gets a code for the TorBox page");
const tb = r.json.code;
check((await call("/web/torbox", { code: "XXXX-XXXX", key: "good-key-0123456789" })).status === 404, "a wrong code sets nothing up");
check((await call("/streams/done", { code: tb }, friend.token)).json.done === false, "until then the TV waits");
check((await call("/web/torbox", { code: tb, key: "good-key-0123456789" })).status === 200, "the key goes in on the phone");
check((await call("/streams/done", { code: tb }, friend.token)).json.done === true, "and the TV hears about it");
check((await addons())[0].includes("/u2/") && !(await addons()).includes(U1), "deleted on AIOStreams: a new one in place of the old link");
check((await call("/web/torbox", { code: tb, key: "good-key-0123456789" })).status === 404, "the code works once");

// The owner's own streams, shared
const share = (on, token = harry.token, account = friend.account) => call("/admin/accounts/share", { account, on }, token);
check((await share(true)).status === 400, "nothing of the owner's to share yet: says so");
const OWN = "https://aio.example/stremio/own/enc/manifest.json";
await call("/sync", { since: 0, entries: [{ k: "addons", t: Date.now(), v: [OWN, "https://other.example/manifest.json"] }] }, harry.token);
check((await share(true, friend.token)).status === 404, "only the owner can share");
const before = await addons();
check((await share(true)).status === 200 && JSON.stringify(await addons()) === JSON.stringify([OWN, ...before]), "the owner's AIOStreams link is given, not their other addons");
const sharedWith = async () => (await call("/admin/accounts", {}, harry.token)).json.accounts.find((a) => a.account === friend.account).shared;
check(await sharedWith(), "and Manage Accounts says so");
check((await call("/admin/accounts", {}, harry.token)).json.accounts.filter((x) => x.shared).length === 1, "for them only, not the owner");
check((await share(false)).status === 200 && JSON.stringify(await addons()) === JSON.stringify(before) && !(await sharedWith()), "taken back: theirs as it was");
check((await share(true, harry.token, harry.account)).status === 400, "not to themself");
down = true;
r = await call("/streams/setup", { key: "good-key-0123456789" }, friend.token);
check(r.status === 503 && !/AIOStreams/.test(JSON.stringify(r.json)), "AIOStreams down: says so, without naming it to a friend");
check(!/tmpl-pass|good-key/.test(JSON.stringify(env.DB.dump("lumos_meta"))), "nothing secret is readable in the database");

// The QR page
const start = async () => (await call("/link/start", { name: "TV" })).json;
let tv = await start();
check((await call("/web/signin", { code: tv.code, email: "friend@example.com", password: "nope" })).status === 401 && (await call("/link/poll", { poll: tv.poll })).json.waiting, "a wrong password lets no TV in");
r = await call("/web/signin", { code: tv.code, email: "friend@example.com", password: "brand new one" });
check(r.status === 200 && !("token" in r.json), "signed in on the phone, which is given no key");
r = await call("/link/poll", { poll: tv.poll });
check(r.json.account === friend.account && r.json.status === "ok", "and the TV is in");
tv = await start();
check((await call("/web/signin", { code: tv.code, email: "new@example.com", password: "brand new too", name: "Jo", create: true })).json.status === "waiting", "a new account from the page waits");
r = await call("/link/poll", { poll: tv.poll });
check(r.json.status === "waiting" && (await call("/sync", { since: 0, entries: [] }, r.json.token)).status === 403, "the TV is told, and can't do anything yet");
check((await call("/web/signin", { code: "XXXX-XXXX", email: "z@example.com", password: "brand new too", create: true })).status === 404, "no code, no account from the page");
const html = await (await worker.fetch(new Request('https://sync.example/signin?code="><script>alert(1)</script>'), env)).text();
check(!html.includes("alert(1)"), "the code in the address can't put anything in the page");

// The first people's Stremio details, typed as a Lumen login
await env.DB.prepare("INSERT INTO lumos_stremio (stremio, account, at) VALUES ('stremio-mark', 'lumos:mark', 1)").run();
await env.DB.prepare("INSERT INTO entries VALUES ('lumos:mark', 'settings', 1, '{}', 1)").run();
check((await call("/account/signin", { email: "mark@example.com", password: "wrong" })).status === 401, "Mark's password still has to be right");
r = await call("/account/signin", { email: "Mark@example.com", password: "stremio pass" });
check(r.json.account === "lumos:mark" && r.json.status === "ok", "Mark's Stremio details open Mark's own account");
stremioAsked = 0;
check((await call("/account/signin", { email: "mark@example.com", password: "stremio pass" })).status === 200 && stremioAsked === 0, "from then on without Stremio");
await call("/account/signin", { email: "nobody@example.com", password: "whatever it is" });
check(stremioAsked === 0, "and with everyone moved, no one's password goes to Stremio");
check((await call("/account/password", { email: "friend@example.com", new: "harrys own login" }, harry.token)).status === 409, "a login can't take someone else's email");
check((await call("/account/password", { email: "harry@example.com", new: "harrys own login" }, harry.token)).status === 200 && (await call("/account/signin", { email: "harry@example.com", password: "harrys own login" })).json.account === harry.account, "an account without a login can be given one from a signed-in device");

// An account from Stremio, no Lumen login: Manage Accounts has its Stremio email, learnt when an app next goes to Stremio
await env.DB.prepare("INSERT INTO lumos_stremio (stremio, account, at) VALUES ('stremio-alex', 'lumos:alex', 1)").run();
const alexIs = async () => (await call("/admin/accounts", {}, harry.token)).json.accounts.find((a) => a.account === "lumos:alex");
r = await call("/signin/stremio", { authKey: "k", name: "Alex's TV" });
check(r.json.account === "lumos:alex", "Alex's Stremio opens Alex's account");
check((await alexIs()).email === "alex@example.com" && (await alexIs()).login === false, "and Manage Accounts shows their email, with no password to reset");
await env.DB.prepare("UPDATE lumos_stremio SET email = NULL WHERE account = 'lumos:alex'").run();
check((await alexIs()).email === null, "(not known: none)");
await call("/import/stremio", { authKey: "k" }, r.json.token);
check((await alexIs()).email === "alex@example.com", "an app keeping Stremio in step fills it in");
check((await call("/account/me", {}, r.json.token)).json.email === null, "it isn't taken for a Lumen login");
check((await call("/admin/accounts", {}, harry.token)).json.accounts.find((a) => a.account === friend.account).login === true, "a friend's own login is one");

console.log(failures.length ? `\n${failures.length} failed` : "\nall passed");
process.exit(failures.length ? 1 : 0);
