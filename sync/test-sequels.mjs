// A new film in a series they've watched (sequels.js): node sync/test-sequels.mjs
import { handleSequels, newToStream, watchedFilms } from "./sequels.js";
import { d1 } from "./d1-sqlite.mjs";

const failures = [];
const check = (ok, what) => { console.log(`${ok ? "  ✓" : "  ✗"} ${what}`); if (!ok) failures.push(what); };
const now = Date.parse("2027-01-02T09:00:00Z");

check(newToStream({ digital: "2026-12-20" }, "2027-01-02"), "out to stream two weeks ago: new");
check(!newToStream({ digital: "2027-01-09" }, "2027-01-02"), "out to stream next week: not yet");
check(!newToStream({ digital: null, cinema: "2026-12-18" }, "2027-01-02"), "only in cinemas: not yet");
check(!newToStream({ digital: "2026-11-01" }, "2027-01-02"), "out for two months: no longer new");

// films by TMDB id: 1 and 2 are a series (100) with 3 (just out to stream), 4 (cinemas only) and 5 (out next year);
// 6 is on its own; 7 is a series (200) whose new film, 8, they've turned down; ttt20 is a show
const film = (id, c, date, digital) => ({ id, imdb_id: `tt${id}`, belongs_to_collection: c ? { id: c } : null, release_date: date,
  release_dates: { results: [{ iso_3166_1: "GB", release_dates: [{ type: 3, release_date: date }, ...(digital ? [{ type: 4, release_date: digital }] : [])] }] } });
const films = { 1: film(1, 100, "2021-01-01"), 2: film(2, 100, "2024-01-01"), 3: film(3, 100, "2026-10-20", "2026-12-28"), 4: film(4, 100, "2026-12-18"),
  6: film(6, 0, "2020-01-01"), 7: film(7, 200, "2020-01-01"), 8: film(8, 200, "2026-10-01", "2026-12-30") };
const part = (id, date) => ({ id, title: `Film ${id}`, release_date: date, overview: "o", genre_ids: [878], vote_average: 8 });
const sets = { 100: [part(1, "2021-01-01"), part(2, "2024-01-01"), part(3, "2026-10-20"), part(4, "2026-12-18"), part(5, "2027-12-01")], 200: [part(7, "2020-01-01"), part(8, "2026-10-01")] };
let asked = 0;
let down = false;
globalThis.fetch = async (url) => {
  asked++;
  if (down) return new Response("no", { status: 500 });
  const p = new URL(url).pathname.replace("/3", "");
  const find = p.match(/^\/find\/tt(\d+)/), movie = p.match(/^\/movie\/(\d+)/), set = p.match(/^\/collection\/(\d+)/);
  const json = find ? (find[1] === "20" ? { tv_results: [{ id: 20, name: "Show" }] } : { movie_results: [{ id: Number(find[1]), title: "x" }] })
    : movie ? films[movie[1]] || film(Number(movie[1]), 0, "2000-01-01") : set ? { parts: sets[set[1]] } : null;
  return json ? new Response(JSON.stringify(json)) : new Response("no", { status: 404 });
};
const fresh = async (data) => {
  const env = { DB: d1(), LUMOS_TMDB_KEY: "k" };
  for (const [k, v] of Object.entries(data)) await env.DB.prepare("INSERT INTO entries (account, k, t, v, s) VALUES ('a', ?, 1, ?, 1)").bind(`${k}:main`, JSON.stringify(v)).run();
  return env;
};
const on = (...ids) => Object.fromEntries(ids.map((i) => [`tt${i}`, { on: true, at: now - 86400e3 }]));
const ask = async (env, at = now) => (await handleSequels({ viewer: "main" }, env, "a", at)).body;

check(watchedFilms({ watched: { ...on(1), "tt9:1:1": { on: true, at: 1 }, tt2: { on: false, at: 1 } }, progress: { tt5: { type: "movie", position: 95, duration: 100, at: 1 }, tt6: { type: "movie", position: 5, duration: 100, at: 1 } } }).join() === "tt1,tt5", "watched films: marks and ones played to the end, no episodes");

let env = await fresh({ watched: on(1, 6, 7, 20), hidden: [{ id: "tt8", type: "movie" }] });
let r = await ask(env);
check(r.films.length === 1 && r.films[0].id === "tt3" && r.films[0].type === "movie" && r.films[0].name === "Film 3", "the new film in a series they've watched, once it's out to stream; not one in cinemas, nor one turned down");
check(!r.partial, "and that's all of them");
asked = 0;
r = await ask(env, now + 3600e3);
check(asked === 0 && r.films.length === 1, "an hour later: answered from what's kept");

r = await ask(await fresh({ watched: on(1, 3) }));
check(r.films.length === 0, "watched already: not shown");
r = await ask(await fresh({ watched: on(1), progress: { tt3: { type: "movie", position: 10, duration: 100, at: now } } }));
check(r.films.length === 0, "started: it's in Continue Watching instead");
r = await ask(await fresh({ watched: on(6) }));
check(r.films.length === 0, "a film in no series: nothing");

// a long history takes a few asks, each within its requests, and gets there
env = await fresh({ watched: on(...Array.from({ length: 120 }, (_, i) => 1000 + i), 1) });
let asks = 0;
do { asked = 0; r = await ask(env); asks++; check(asked <= 40, `ask ${asks}: ${asked} requests`); } while (r.partial && asks < 20);
check(!r.partial && r.films[0]?.id === "tt3", `120 films: all looked at after ${asks} asks`);

down = true;
r = await ask(await fresh({ watched: on(1) }));
check(r.films.length === 0 && r.partial === true, "TMDB down: nothing, and asks again");

if (failures.length) { console.log(`\n${failures.length} failed`); process.exit(1); }
console.log("\nall passed");
