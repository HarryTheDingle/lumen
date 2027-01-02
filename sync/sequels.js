// A new film in a series they've watched one of (POST /sequels { viewer } → { films: [title], partial? }): Dune: Part Three
// for someone who's watched Part One. Only once it's out to stream, and for its first three weeks (as long as its card says
// New Movie); never one they've watched, started or said Not Interested to. The series are TMDB's collections.
//
// What's learnt is kept in lumos_meta for everyone: each film's series ("series:<tt>", a month: a film joins one when its
// sequel's announced), each series' films ("collection:<id>", two days) and each recent film's dates ("film:<id>", half a
// day). A Worker has 50 outside requests: a long history is worked through over a few asks, the latest watched first.

import { buildTitle, findByImdb, tmdbGet } from "./tmdb.js";
import { factsOf } from "./labels.js";
import { hiddenOf, load } from "./picks.js";

const DAY = 86400e3;
const SERIES_MS = 30 * DAY;
const COLLECTION_MS = 2 * DAY;
const FILM_MS = DAY / 2;
const BUDGET = 40;
const FILMS_MOST = 400;
const FINDS_MOST = 15; // (each is a request and a look in the database)
const NEW_DAYS = 21;
const CINEMA_DAYS = 400; // (a film can come to streaming long after its first showing)

/** The films they've watched (a mark, or played to the end), latest first. Whole shows are among the marks: told apart later */
export function watchedFilms(data) {
  const at = new Map();
  for (const [id, w] of Object.entries(data.watched || {})) if (/^tt\d+$/.test(id) && w && w.on !== false) at.set(id, w.at || 0);
  for (const [id, p] of Object.entries(data.progress || {})) {
    if (/^tt\d+$/.test(id) && p && p.type === "movie" && p.duration > 0 && p.position / p.duration >= 0.9) at.set(id, Math.max(at.get(id) || 0, p.at || 0));
  }
  return [...at.entries()].sort((a, b) => b[1] - a[1]).map(([id]) => id).slice(0, FILMS_MOST);
}

/** Whether a film with these dates (labels.js factsOf) came out to stream in the last three weeks, by [today] */
export function newToStream(facts, today) {
  const out = facts && (facts.digital || facts.physical);
  const days = out ? (Date.parse(today) - Date.parse(out)) / DAY : -1;
  return days >= 0 && days <= NEW_DAYS;
}

async function metas(env, keys) {
  const out = new Map();
  for (let i = 0; i < keys.length; i += 90) {
    const some = keys.slice(i, i + 90);
    const rows = (await env.DB.prepare(`SELECT k, v FROM lumos_meta WHERE k IN (${some.map(() => "?").join(",")})`).bind(...some).all()).results || [];
    for (const r of rows) { try { out.set(r.k, JSON.parse(r.v)); } catch (_) { /* asked again */ } }
  }
  return out;
}

export async function handleSequels(body, env, account, now) {
  const viewer = typeof body.viewer === "string" && /^[\w-]{1,40}$/.test(body.viewer) ? body.viewer : null;
  if (!viewer) return { status: 400, body: { error: "Which profile?" } };
  const data = await load(env, account, viewer);
  const films = watchedFilms(data);
  if (!films.length || !env.LUMOS_TMDB_KEY) return { status: 200, body: { films: [] } };
  const budget = { used: 0, max: BUDGET };
  const get = (path) => tmdbGet(env, path, { language: "en-GB", budget });
  const today = new Date(now).toISOString().slice(0, 10);
  const writes = [];
  const keep = (k, v) => writes.push(env.DB.prepare("INSERT OR REPLACE INTO lumos_meta (k, v) VALUES (?, ?)").bind(k, JSON.stringify(v)));
  let partial = false;

  // which series each is in
  const known = await metas(env, films.map((t) => `series:${t}`));
  const finds = await metas(env, films.filter((t) => !known.has(`series:${t}`)).map((t) => `find:${t}`));
  const series = new Set();
  let asked = 0;
  for (const tt of films) {
    const had = known.get(`series:${tt}`);
    if (had && had.c) series.add(had.c);
    if (had && now - had.at < SERIES_MS) continue;
    // (a few requests left for the series themselves; one gone stale does until there's room to ask again)
    if (budget.used >= BUDGET - 14) { if (!had) partial = true; continue; }
    let f = finds.get(`find:${tt}`);
    if (!f) {
      if (asked++ >= FINDS_MOST) { if (!had) partial = true; continue; }
      f = await findByImdb(env, tt, { budget, writes });
      if (f === undefined) { partial = true; continue; }
    }
    if (!f || !f.id || f.kind !== "movie") { keep(`series:${tt}`, { c: 0, at: now }); continue; }
    const d = await get(`/movie/${f.id}`);
    if (!d) { partial = true; continue; }
    const c = (d.belongs_to_collection && d.belongs_to_collection.id) || 0;
    keep(`series:${tt}`, { c, at: now });
    if (c) series.add(c);
  }

  // each series' films that came out lately
  const parts = new Map();
  const sets = await metas(env, [...series].map((c) => `collection:${c}`));
  for (const c of series) {
    let set = sets.get(`collection:${c}`);
    if (!set || now - set.at > COLLECTION_MS) {
      const j = await get(`/collection/${c}`);
      if (j) {
        set = { at: now, parts: (j.parts || []).filter((p) => p.release_date && !p.adult).map((p) => ({
          id: p.id, name: p.title || "", date: p.release_date, overview: (p.overview || "").slice(0, 300), genres: p.genre_ids || [], rating: p.vote_average || 0,
        })) };
        keep(`collection:${c}`, set);
      } else partial = true;
    }
    for (const p of (set && set.parts) || []) {
      const days = (now - Date.parse(p.date)) / DAY;
      if (days >= 0 && days <= CINEMA_DAYS) parts.set(p.id, p);
    }
  }

  // and of those, the ones just out to stream
  const skip = new Set([...films, ...Object.keys(data.progress || {}), ...Object.keys(data.cwDismissed || {}), ...hiddenOf(data).map((h) => h.id)]);
  const dates = await metas(env, [...parts.keys()].map((id) => `film:${id}`));
  const out = [];
  for (const p of parts.values()) {
    let film = dates.get(`film:${p.id}`);
    if (!film || now - film.at > FILM_MS) {
      const d = await get(`/movie/${p.id}?append_to_response=release_dates,external_ids`);
      if (d) {
        film = { at: now, tt: d.imdb_id || (d.external_ids && d.external_ids.imdb_id) || "", facts: factsOf("movie", d) };
        keep(`film:${p.id}`, film);
      } else partial = true;
    }
    if (!film || !/^tt\d+$/.test(film.tt) || skip.has(film.tt) || !newToStream(film.facts, today)) continue;
    out.push({ on: film.facts.digital || film.facts.physical, title: buildTitle({ id: film.tt, type: "movie", name: p.name, year: p.date, description: p.overview, genres: p.genres, rating: p.rating }) });
  }
  if (writes.length) await env.DB.batch(writes);
  out.sort((a, b) => (a.on < b.on ? 1 : -1));
  return { status: 200, body: { films: out.slice(0, 6).map((x) => x.title), partial } };
}
