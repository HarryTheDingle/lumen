// Lumen's own accounts (an email and password, no Stremio), the owner's Manage Accounts page, and setting up someone's
// streams on the owner's AIOStreams from nothing but their TorBox key.
//
//   POST /account/create { email, password, name, device } → { token, account, status: "waiting" }
//   POST /account/signin { email, password, device }       → { token, account, status }
//   POST /account/me           (signed in, waiting too) → { status, email, owner, streams, streamsReady }
//   POST /account/password { old, new }     (signed in) → { ok }       { email, new } gives a Stremio account its first
//   POST /web/signin { code, email, password, name?, create? } → { status }   the /signin page: lets the TV with that code in
//   POST /web/torbox { code, key }                      → { ok }       the /torbox page, with a code from /streams/start
//   POST /streams/start                     (signed in) → { code, path, expires }
//   POST /streams/setup { key }             (signed in) → { ok }       their own copy of the template, with their key, put in their addons
//   POST /admin/accounts                        (owner) → { accounts, waiting }
//   POST /admin/accounts/set { account, status } (owner) → { ok }      "ok" (approve, unblock), "blocked", "declined"
//   POST /admin/accounts/reset { account }      (owner) → { password } a new password to tell them
//   POST /admin/accounts/share { account, on }  (owner) → { ok }      the owner's own AIOStreams link, given or taken back
//   POST /admin/streams { url?, uuid?, password?, accessKey? } (owner) → { url, uuid, set }  the AIOStreams template
//
// The apps are public downloads, so a new account can do nothing until the owner lets it in. The owner is the account
// (or accounts, comma between) in the LUMOS_OWNER secret.

import { seal, open } from "./seal.js";
import { tidyCode } from "./signin-page.js";

const TORBOX = "https://api.torbox.app/v1/api/user/me";
const ROUNDS = 50000;
const MAX_WAITING = 50;
const WAITING_MS = 30 * 86400000;
const AIO = "aioTemplate";

const hex = (bytes) => [...bytes].map((b) => b.toString(16).padStart(2, "0")).join("");
const random = (n) => hex(crypto.getRandomValues(new Uint8Array(n)));
const answer = (status, body) => ({ status, body });
const no = (status, error) => answer(status, { error });
const first = async (statement) => (await statement.all()).results?.[0];

/** Passwords and AIOStreams' logins need the server's own key: without it they can't be kept safely */
const hasKey = (env) => typeof env.LUMOS_ENTRY_KEY === "string" && env.LUMOS_ENTRY_KEY.length >= 16;

export function isOwner(env, account) {
  return typeof env.LUMOS_OWNER === "string" && env.LUMOS_OWNER.split(",").map((s) => s.trim()).filter(Boolean).includes(account);
}

function emailOf(v) {
  const e = typeof v === "string" ? v.trim().toLowerCase() : "";
  return e.length <= 200 && /^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(e) ? e : "";
}

/** PBKDF2 of the password mixed with the server's key first, so a copy of the database alone can't be guessed at */
async function hashed(env, password, salt, rounds) {
  const text = new TextEncoder();
  const pepper = await crypto.subtle.importKey("raw", text.encode("lumen-password\n" + env.LUMOS_ENTRY_KEY), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const mixed = await crypto.subtle.sign("HMAC", pepper, text.encode(password));
  const key = await crypto.subtle.importKey("raw", mixed, "PBKDF2", false, ["deriveBits"]);
  return hex(new Uint8Array(await crypto.subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt: text.encode(salt), iterations: rounds }, key, 256)));
}

/** What's kept for a password: "rounds:salt:hash" */
async function kept(env, password) {
  const salt = random(16);
  return `${ROUNDS}:${salt}:${await hashed(env, password, salt, ROUNDS)}`;
}

async function matches(env, password, stored) {
  // (no such account: the same work, so the time taken doesn't say which emails have one)
  const [rounds, salt, hash] = (stored || `${ROUNDS}:none:${"0".repeat(64)}`).split(":");
  const got = await hashed(env, password, salt, Number(rounds));
  let d = got.length ^ hash.length;
  for (let i = 0; i < got.length; i++) d |= got.charCodeAt(i) ^ hash.charCodeAt(i);
  return d === 0 && !!stored;
}

const passwordOk = (p) => typeof p === "string" && p.length >= 8 && p.length <= 200;

/** Checks and keeps a new account, waiting: { account } or the answer that says why not */
async function makeAccount(body, env, now) {
  if (!hasKey(env)) return no(503, "Accounts can't be made on this server yet.");
  const email = emailOf(body.email);
  if (!email) return no(400, "Enter your email address.");
  if (!passwordOk(body.password)) return no(400, "Choose a password of at least 8 characters.");
  const name = typeof body.name === "string" ? body.name.trim().slice(0, 40) : "";
  await env.DB.prepare("DELETE FROM lumos_devices WHERE account IN (SELECT account FROM lumos_people WHERE status = 'waiting' AND created < ?)").bind(now - WAITING_MS).run();
  await env.DB.prepare("DELETE FROM lumos_people WHERE status = 'waiting' AND created < ?").bind(now - WAITING_MS).run();
  const waiting = (await first(env.DB.prepare("SELECT count(*) n FROM lumos_people WHERE status = 'waiting'"))).n;
  if (waiting >= MAX_WAITING) return no(429, "Too many people are waiting to join. Try again another day.");
  const taken = "There's already an account with that email. Sign in instead.";
  if (await first(env.DB.prepare("SELECT 1 n FROM lumos_people WHERE email = ?").bind(email))) return no(409, taken);
  const account = `lumos:${random(12)}`;
  await env.DB.prepare("INSERT OR IGNORE INTO lumos_people (account, email, name, password, status, created) VALUES (?, ?, ?, ?, 'waiting', ?)")
    .bind(account, email, name, await kept(env, body.password), now).run();
  // (the same email twice at once: only one is kept)
  if ((await first(env.DB.prepare("SELECT account FROM lumos_people WHERE email = ?").bind(email)))?.account !== account) return no(409, taken);
  return { account, status: "waiting" };
}

export async function createAccount(body, env, now, newDevice, device) {
  const made = await makeAccount(body, env, now);
  return made.account ? answer(200, { token: await newDevice(env, made.account, device), ...made }) : made;
}

/**
 * The first people's accounts came from Stremio, which checked their password: Lumen never had one. The first time they
 * type the same email and password here, Stremio is asked once, their own account is opened, and that's their Lumen login
 * from then on. Stops by itself once every account from Stremio has a login.
 */
async function fromStremio(email, password, env, now, stremio) {
  const left = await first(env.DB.prepare("SELECT 1 n FROM lumos_stremio s LEFT JOIN lumos_people p ON p.account = s.account WHERE p.password IS NULL LIMIT 1"));
  if (!left) return null;
  let login;
  try { login = await stremio("login", { type: "Login", email, password, facebook: false }); } catch (_) { return null; }
  const id = login?.user?._id;
  if (typeof id !== "string") return null;
  const account = (await first(env.DB.prepare("SELECT account FROM lumos_stremio WHERE stremio = ?").bind(id)))?.account;
  if (!account) return null;
  await env.DB.prepare("INSERT INTO lumos_people (account, email, name, password, status, created) VALUES (?, ?, '', ?, 'ok', ?) ON CONFLICT (account) DO UPDATE SET email = excluded.email, password = excluded.password WHERE lumos_people.password IS NULL")
    .bind(account, email, await kept(env, password), now).run();
  return first(env.DB.prepare("SELECT account, password, status FROM lumos_people WHERE account = ? AND email = ?").bind(account, email));
}

/** Whose email and password these are: { account, status } or the answer that says why not */
async function whose(body, env, now, stremio) {
  if (!hasKey(env)) return no(503, "Accounts aren't set up on this server yet.");
  const email = emailOf(body.email);
  if (!email || typeof body.password !== "string" || !body.password || body.password.length > 200) return no(400, "Enter your email and password.");
  if (env.LOGIN_LIMIT && !(await env.LOGIN_LIMIT.limit({ key: email })).success) return no(429, "Too many tries. Wait a minute and try again.");
  let person = await first(env.DB.prepare("SELECT account, password, status FROM lumos_people WHERE email = ?").bind(email));
  if (!person) person = await fromStremio(email, body.password, env, now, stremio);
  if (!(await matches(env, body.password, person?.password))) return no(401, "That email and password don't match a Lumen account.");
  if (person.status === "blocked") return no(403, "This account has been turned off.");
  return { account: person.account, status: person.status };
}

export async function signInAccount(body, env, now, newDevice, device, stremio) {
  const who = await whose(body, env, now, stremio);
  return who.account ? answer(200, { token: await newDevice(env, who.account, device), ...who }) : who;
}

/** The /signin page: the device showing the code joins the account; the browser itself is given nothing */
export async function webSignIn(body, env, now, stremio) {
  const code = tidyCode(body.code);
  const waiting = "SELECT 1 n FROM lumos_links WHERE code = ? AND account IS NULL AND expires >= ?";
  if (!code || !(await first(env.DB.prepare(waiting).bind(code, now)))) return no(404, "No TV is waiting with that code. Check it, or get a new one on the TV.");
  const who = body.create === true ? await makeAccount(body, env, now) : await whose(body, env, now, stremio);
  if (!who.account) return who;
  await env.DB.prepare("UPDATE lumos_links SET account = ? WHERE code = ? AND account IS NULL").bind(who.account, code).run();
  return answer(200, { status: who.status });
}

export async function accountMe(env, me) {
  const person = await first(env.DB.prepare("SELECT email FROM lumos_people WHERE account = ?").bind(me.account));
  const [template, mine] = await Promise.all([readMeta(env, AIO), readMeta(env, `aio:${me.account}`)]);
  return answer(200, { status: me.status, email: person?.email || null, owner: isOwner(env, me.account), streams: !!template, streamsReady: !!mine });
}

export async function changePassword(body, env, me) {
  const person = await first(env.DB.prepare("SELECT email, password FROM lumos_people WHERE account = ?").bind(me.account));
  if (!hasKey(env)) return no(503, "Accounts aren't set up on this server yet.");
  if (!person?.password) {
    // (an account from Stremio, with no Lumen login yet: this device is signed in to it, so it can give it one)
    const email = emailOf(body.email);
    if (!email) return no(400, "Enter your email address.");
    if (!passwordOk(body.new)) return no(400, "Choose a password of at least 8 characters.");
    if (await first(env.DB.prepare("SELECT 1 n FROM lumos_people WHERE email = ? AND account <> ?").bind(email, me.account))) return no(409, "Another account has that email.");
    await env.DB.prepare("INSERT INTO lumos_people (account, email, name, password, status, created) VALUES (?, ?, '', ?, 'ok', ?) ON CONFLICT (account) DO UPDATE SET email = excluded.email, password = excluded.password")
      .bind(me.account, email, await kept(env, body.new), Date.now()).run();
    return answer(200, { ok: true });
  }
  if (env.LOGIN_LIMIT && !(await env.LOGIN_LIMIT.limit({ key: person.email })).success) return no(429, "Too many tries. Wait a minute and try again.");
  if (typeof body.old !== "string" || body.old.length > 200 || !(await matches(env, body.old, person.password))) return no(403, "That isn't your current password.");
  if (!passwordOk(body.new)) return no(400, "Choose a password of at least 8 characters.");
  await env.DB.prepare("UPDATE lumos_people SET password = ? WHERE account = ?").bind(await kept(env, body.new), me.account).run();
  return answer(200, { ok: true });
}

// ---- Manage Accounts (the owner) ----

export async function listAccounts(env, me) {
  const mine = await ownStreams(env, me.account);
  const people = (await env.DB.prepare("SELECT account, email, name, status, created FROM lumos_people").all()).results || [];
  const devices = (await env.DB.prepare("SELECT account, name, created, seen FROM lumos_devices ORDER BY seen DESC").all()).results || [];
  const all = new Map(people.map((p) => [p.account, { ...p, devices: [], seen: 0, stremio: !p.email }]));
  for (const d of devices) {
    if (!all.has(d.account)) all.set(d.account, { account: d.account, email: null, name: "", status: "ok", created: d.created, devices: [], seen: 0, stremio: true });
    const a = all.get(d.account);
    if (a.devices.length < 5) a.devices.push(d.name);
    a.seen = Math.max(a.seen, d.seen);
    a.created = Math.min(a.created, d.created);
  }
  // (no Lumen login yet: the email of the Stremio account it came from. login: whether there's a password to reset)
  const from = new Map(((await env.DB.prepare("SELECT account, email FROM lumos_stremio WHERE email IS NOT NULL ORDER BY at DESC").all()).results || []).map((s) => [s.account, s.email]));
  for (const a of all.values()) { a.login = !!a.email; a.email ||= from.get(a.account) || null; }
  const order = { waiting: 0, ok: 1, blocked: 2 };
  // (who has the owner's own streams: see shareStreams)
  const lists = mine.length ? (await env.DB.prepare("SELECT account, v FROM entries WHERE k = 'addons'").all()).results || [] : [];
  const shared = new Set();
  for (const l of lists) if ((await addonLinks(env, l.v))?.some((a) => mine.includes(a))) shared.add(l.account);
  const accounts = [...all.values()].map((a) => ({ ...a, owner: isOwner(env, a.account), current: a.account === me.account, shared: shared.has(a.account) && !isOwner(env, a.account) }))
    .sort((a, b) => order[a.status] - order[b.status] || b.seen - a.seen);
  return answer(200, { accounts, waiting: accounts.filter((a) => a.status === "waiting").length });
}

export async function setAccount(body, env, now) {
  const account = typeof body.account === "string" ? body.account : "";
  const person = await first(env.DB.prepare("SELECT status FROM lumos_people WHERE account = ?").bind(account));
  const known = person || await first(env.DB.prepare("SELECT 1 n FROM lumos_devices WHERE account = ?").bind(account));
  if (!known) return no(404, "That account isn't there any more.");
  if (isOwner(env, account)) return no(400, "Your own account can't be changed here.");
  if (body.status === "declined") {
    // (only someone still waiting: an account in use is blocked, never deleted from here)
    if (person?.status !== "waiting") return no(400, "Only a new request can be declined.");
    await env.DB.batch([
      env.DB.prepare("DELETE FROM lumos_devices WHERE account = ?").bind(account),
      env.DB.prepare("DELETE FROM lumos_people WHERE account = ? AND status = 'waiting'").bind(account),
    ]);
    return answer(200, { ok: true });
  }
  if (body.status !== "ok" && body.status !== "blocked") return no(400, "Which way?");
  // (a Stremio account has no row until it's first blocked)
  await env.DB.prepare("INSERT INTO lumos_people (account, email, name, password, status, created) VALUES (?, NULL, '', NULL, ?, ?) ON CONFLICT (account) DO UPDATE SET status = excluded.status")
    .bind(account, body.status, now).run();
  return answer(200, { ok: true });
}

export async function resetPassword(body, env) {
  const account = typeof body.account === "string" ? body.account : "";
  const person = await first(env.DB.prepare("SELECT password FROM lumos_people WHERE account = ?").bind(account));
  if (!person?.password || !hasKey(env)) return no(400, "This account has no Lumen login yet. They can set one in Profile, Account.");
  // (easy to read out: no 0/O, 1/I/L)
  const letters = "abcdefghjkmnpqrstuvwxyz23456789";
  const c = [...crypto.getRandomValues(new Uint8Array(12))].map((b) => letters[b % letters.length]).join("");
  const password = `${c.slice(0, 4)}-${c.slice(4, 8)}-${c.slice(8)}`;
  await env.DB.prepare("UPDATE lumos_people SET password = ? WHERE account = ?").bind(await kept(env, password), account).run();
  return answer(200, { password });
}

const linkOf = (a) => (typeof a === "string" ? a : a?.url);

/** An account's addon links as kept, or null when they can't be read */
async function addonLinks(env, sealed) {
  const plain = await open(env, "addons", sealed);
  if (plain === null) return null;
  try { const list = JSON.parse(plain); return Array.isArray(list) ? list.map(linkOf).filter((a) => typeof a === "string") : []; } catch (_) { return []; }
}

/** The AIOStreams links in an account's own addons (…/stremio/<uuid>/<password>/manifest.json) */
async function ownStreams(env, account) {
  const row = await first(env.DB.prepare("SELECT v FROM entries WHERE account = ? AND k = 'addons'").bind(account));
  return ((row && await addonLinks(env, row.v)) || []).filter((a) => /^https:\/\/[^/]+\/(.+\/)?stremio\/[^/]+\/[^/]+\/manifest\.json$/.test(a));
}

/**
 * The owner's own AIOStreams link given to someone (family, not a friend with a key of their own), or taken back: they
 * play on the owner's debrid login and anything else that configuration has.
 */
export async function shareStreams(body, env, me, now) {
  const account = typeof body.account === "string" ? body.account : "";
  const person = await first(env.DB.prepare("SELECT status FROM lumos_people WHERE account = ?").bind(account));
  if (!person && !(await first(env.DB.prepare("SELECT 1 n FROM lumos_devices WHERE account = ?").bind(account)))) return no(404, "That account isn't there any more.");
  if (isOwner(env, account)) return no(400, "They're your streams already.");
  if (person && person.status !== "ok") return no(400, "Let them in first.");
  const mine = await ownStreams(env, me.account);
  if (!mine.length) return no(400, "There's no AIOStreams link in your own addons to share.");
  const kept = body.on === false ? await changeAddons(env, account, [], mine, now) : await changeAddons(env, account, mine, [], now);
  return kept ? answer(200, { ok: true }) : no(503, "Their addons can't be read on the server right now.");
}

// ---- Streams: a copy of the owner's AIOStreams template per person ----

async function readMeta(env, k) {
  const row = await first(env.DB.prepare("SELECT v FROM lumos_meta WHERE k = ?").bind(k));
  if (!row) return null;
  try { return JSON.parse(await open(env, k, row.v)); } catch (_) { return null; }
}

async function writeMeta(env, k, v) {
  await env.DB.prepare("INSERT INTO lumos_meta (k, v) VALUES (?, ?) ON CONFLICT (k) DO UPDATE SET v = excluded.v").bind(k, await seal(env, k, JSON.stringify(v))).run();
}

const basic = (uuid, password) => "Basic " + btoa(String.fromCharCode(...new TextEncoder().encode(`${uuid}:${password}`)));

/** One call to AIOStreams' user API: { status, data, error }; status 0 when it can't be reached */
async function aio(url, method, auth, body) {
  try {
    const r = await fetch(`${url}/api/v1/user${method === "GET" ? "?raw=true" : ""}`, {
      method,
      headers: { ...(auth ? { Authorization: auth } : {}), ...(body ? { "Content-Type": "application/json" } : {}) },
      body: body ? JSON.stringify(body) : undefined,
      signal: AbortSignal.timeout(45000),
    });
    const o = await r.json().catch(() => null);
    return { status: r.ok && o?.success ? 200 : r.ok ? 502 : r.status, data: o?.data, error: o?.error?.message || o?.detail || "" };
  } catch (_) {
    return { status: 0, data: null, error: "" };
  }
}

/** The owner's AIOStreams address and template; checked before it's kept. With nothing sent, what's kept (never its password) */
export async function streamsTemplate(body, env) {
  const had = await readMeta(env, AIO);
  if (body.url !== undefined) {
    if (!hasKey(env)) return no(503, "The server's LUMOS_ENTRY_KEY isn't set, so this can't be kept safely.");
    let url;
    try { url = new URL(String(body.url).trim()); } catch (_) { return no(400, "Enter your AIOStreams address, starting https://"); }
    if (url.protocol !== "https:") return no(400, "The address has to start https:// so TorBox keys are safe on the way.");
    // (a link copied from the configure or install page works too: it's cut back to the server's address)
    const base = url.origin + url.pathname.replace(/\/(stremio|configure|api)(\/.*)?$/, "").replace(/\/+$/, "");
    const uuid = String(body.uuid || "").trim();
    if (!/^[\w.-]{2,64}$/.test(uuid)) return no(400, "Enter the template's UUID.");
    // (left empty: the password already kept, only ever for the same server)
    const same = had && had.url === base && had.uuid === uuid;
    const password = body.password ? String(body.password) : same ? had.password : "";
    if (!password) return no(400, "Enter the template's password.");
    const accessKey = body.accessKey ? String(body.accessKey) : same ? had.accessKey || "" : "";
    const got = await aio(base, "GET", basic(uuid, password));
    if (got.status === 0) return no(502, "AIOStreams can't be reached at that address. It has to work from outside your home.");
    if (got.status !== 200 || !got.data?.userData) return no(400, got.error || "AIOStreams didn't accept that UUID and password.");
    await writeMeta(env, AIO, { url: base, uuid, password, accessKey });
    return answer(200, { set: true, url: base, uuid, accessKey: !!accessKey });
  }
  return answer(200, { set: !!had, url: had?.url || "", uuid: had?.uuid || "", accessKey: !!had?.accessKey });
}

/** The template made [key]'s: nothing of the owner's identity or debrid logins goes with it */
export function personalConfig(template, key, accessKey) {
  const config = structuredClone(template);
  for (const k of ["uuid", "encryptedPassword", "trusted", "ip", "accessKey", "parentConfig", "linkedAccounts"]) delete config[k];
  const torbox = (config.services || []).find((s) => s.id === "torbox") || {};
  config.services = [{ ...torbox, id: "torbox", enabled: true, credentials: { apiKey: key } }];
  if (accessKey) config.accessKey = accessKey;
  return config;
}

/** [add] put first in the account's addons and [drop] taken out (every device gets it with its next sync) */
async function changeAddons(env, account, add, drop, now) {
  const row = await first(env.DB.prepare("SELECT t, v FROM entries WHERE account = ? AND k = 'addons'").bind(account));
  let list = [];
  if (row) {
    const plain = await open(env, "addons", row.v);
    // (sealed with a key this server no longer has: left alone rather than written over)
    if (plain === null) return false;
    try { list = JSON.parse(plain) || []; } catch (_) { /* replaced */ }
  }
  if (!Array.isArray(list)) list = [];
  const has = (a) => list.some((x) => linkOf(x) === a);
  const gone = drop.filter((a) => !add.includes(a));
  if (add.every(has) && !gone.some(has)) return true;
  const next = [...add, ...list.filter((a) => !add.includes(linkOf(a)) && !gone.includes(linkOf(a)))];
  await env.DB.prepare("INSERT INTO entries (account, k, t, v, s) VALUES (?, 'addons', ?, ?, ?) ON CONFLICT (account, k) DO UPDATE SET t = excluded.t, v = excluded.v, s = excluded.s")
    .bind(account, Math.max(now, (Number(row?.t) || 0) + 1), await seal(env, "addons", JSON.stringify(next)), now).run();
  return true;
}

export async function setUpStreams(body, env, me, now) {
  const r = await personalStreams(body, env, me);
  if (r.status !== 200) return r;
  if (!(await changeAddons(env, me.account, [r.body.url], r.body.replaces ? [r.body.replaces] : [], now))) return no(503, "Your addons can't be read on the server right now.");
  return answer(200, { ok: true });
}

/** The /torbox page: the code says whose TV it is, once */
export async function webTorBox(body, env, now) {
  const code = tidyCode(body.code);
  const setup = code && await first(env.DB.prepare("SELECT account FROM lumos_iptv_setup WHERE code = ? AND expires >= ?").bind(code, now));
  if (!setup) return no(404, "That code has run out. Get a new one on the TV.");
  const person = await first(env.DB.prepare("SELECT status FROM lumos_people WHERE account = ?").bind(setup.account));
  if (person && person.status !== "ok") return no(403, "This account isn't in use.");
  const r = await setUpStreams(body, env, { account: setup.account }, now);
  if (r.status === 200) await env.DB.prepare("DELETE FROM lumos_iptv_setup WHERE code = ?").bind(code).run();
  return r;
}

async function personalStreams(body, env, me) {
  const key = typeof body.key === "string" ? body.key.trim() : "";
  if (!/^[\w-]{16,100}$/.test(key)) return no(400, "That doesn't look like a TorBox API key. It's at torbox.app/settings.");
  // (only the owner hears about AIOStreams: to everyone else it's just their streams)
  const own = isOwner(env, me.account);
  const quiet = no(503, own ? "AIOStreams didn't answer. Try again in a minute." : "Your streams can't be set up right now. Try again in a few minutes.");
  const refused = (r) => own ? no(502, `AIOStreams said no: ${r.error || r.status}`) : no(502, "Your streams couldn't be set up. Tell whoever gave you Lumen.");
  const template = await readMeta(env, AIO);
  if (!template) return no(503, own ? "Add your AIOStreams in Manage Accounts first." : "Streams aren't ready on Lumen yet. Tell whoever gave you Lumen.");
  let torbox;
  try { torbox = await fetch(TORBOX, { headers: { Authorization: `Bearer ${key}` }, signal: AbortSignal.timeout(15000) }); } catch (_) { return no(503, "TorBox can't be reached right now. Try again in a minute."); }
  if (torbox.status === 401 || torbox.status === 403) return no(400, "TorBox didn't accept that key. Copy it again from torbox.app/settings.");
  if (!torbox.ok) return no(503, "TorBox can't be reached right now. Try again in a minute.");
  const got = await aio(template.url, "GET", basic(template.uuid, template.password));
  if (got.status !== 200 || !got.data?.userData) return quiet;
  const config = personalConfig(got.data.userData, key, template.accessKey);

  // (set up before: the same one is given the new key and the template as it is now, so its link stays the same)
  const mine = await readMeta(env, `aio:${me.account}`);
  if (mine && mine.server === template.url) {
    const put = await aio(template.url, "PUT", basic(mine.uuid, mine.password), { config });
    if (put.status === 200) return answer(200, { url: mine.url });
    if (put.status === 0 || put.status === 429 || put.status >= 500) return quiet;
    // (gone from AIOStreams: a new one)
    if (put.status !== 401 && put.status !== 404 && !/uuid|password|not found/i.test(put.error)) return refused(put);
  }
  const password = random(24);
  const made = await aio(template.url, "POST", null, { config, password });
  if (made.status === 0) return quiet;
  if (made.status !== 200 || !made.data?.uuid || !made.data?.encryptedPassword) return refused(made);
  const url = `${template.url}/stremio/${encodeURIComponent(made.data.uuid)}/${encodeURIComponent(made.data.encryptedPassword)}/manifest.json`;
  await writeMeta(env, `aio:${me.account}`, { server: template.url, uuid: made.data.uuid, password, url });
  return answer(200, { url, replaces: mine?.url || null });
}
