# Lumen Feed

A short-video app, in progress. Working today: accounts, upload, background processing, a feed with likes and follows, and a "For you" feed you can steer: every video says why it is there, four sliders change the ranking, and "Less like this" hides a video and lowers its creator. The ranked feed is kept as a snapshot in Redis, so paging is stable and a busy feed is cheap.

## Run it

Needs JDK 21, Maven, Node.js 22.12 or newer, **FFmpeg** (step 2 onward) and **Docker Desktop** (step 3 onward).

Install FFmpeg on Windows, then open a *new* terminal and check it:

    winget install Gyan.FFmpeg
    ffmpeg -version

Start the database and Redis (once per session; the database keeps its data between runs, Redis is only a cache):

    docker compose up -d

The database listens on port 5433 and Redis on 6380 (not the usual 5432 and 6379), so they cannot clash with ones installed on your computer.

Terminal 1 (`mvn test` needs Docker running, because the tests start their own throwaway PostgreSQL and Redis):

    cd backend
    mvn test
    mvn spring-boot:run

Terminal 2:

    cd frontend
    npm install
    npm run dev

Open http://localhost:5173. Sign up, then upload a short MP4 (H.264) or WebM file, up to 100 MB.
The video shows "Processing..." until its thumbnail and 480p version are ready.
Stop the database with `docker compose down` (add `-v` to also erase its data).

## API
| | |
|---|---|
| `POST /api/auth/register`, `POST /api/auth/login` | Return a token and the user. |
| `GET /api/auth/me` | Who am I? (login needed) |
| `POST /api/videos` | Upload (login needed). The uploader owns the video. |
| `GET /api/videos/mine` | Your videos in every status (login needed). |
| `GET /api/videos/{id}/stream`, `/thumbnail` | Play and poster. Public, because a `<video>` tag cannot send a token. |
| `GET /api/feed?following=&after=&limit=` | "For you": ranked by your sliders, each video with a `why` list. The reply says `source`: `cache` or `database`. `after` is an opaque cursor: send back what `nextCursor` gave you. `following=true`: newest first from people you follow (login needed). Open to visitors otherwise. |
| `GET` / `PUT /api/me/preferences` | Your four sliders, 0 to 100 each (login needed). |
| `PUT` / `DELETE /api/videos/{id}/less` | "Less like this" and undo (login needed). |
| `PUT` / `DELETE /api/videos/{id}/like` | Like or unlike (login needed). Repeating is safe. |
| `PUT` / `DELETE /api/users/{name}/follow` | Follow or unfollow (login needed). |
| `GET /api/users/{name}` | Public profile with follower counts. |

## Roadmap
1. Upload and play (done)
2. Background processing with FFmpeg: thumbnail and 480p version (done)
3. Users, PostgreSQL, feed, likes, follows (done)
   - Part 1: PostgreSQL, migrations, sign up and log in (done)
   - Part 2: videos in the database, feed with paging, likes, follows (done)
4. Explainable, controllable feed: why, sliders, less like this (done; session limit comes later)
5. Redis, Kafka, load tests
   - Part 1: Redis feed snapshots and a load test (done)
   - Part 2: Kafka events and view counts
   - Resumable uploads are postponed (not needed to finish this step)
6. Own workflow engine
7. Container runtime and AI titles and tags

## Decisions so far
- Video files live on local disk. Their details (owner, title, status) live in PostgreSQL, so a video can point at its owner and be liked.
- The file's first bytes are checked, not the type the browser declares. This is a basic check, not full validation.
- The file is written first and the database row second. If the row cannot be written, the file is deleted again, so a listed video always has its file.
- A video's status (PROCESSING, READY, FAILED) is the job record, now a column in the `videos` table. After a restart, unfinished videos are picked up again, so a crash loses no work. Step 6 replaces this with a proper engine.
- ffmpeg runs as a separate program with a time limit. Arguments are passed as a list, never through a shell.
- Outputs are written to temporary files and renamed, so a crash never leaves a half-written video that looks finished.
- The schema is built by numbered Flyway migrations (`backend/src/main/resources/db/migration`), never edited by hand. Queries are plain SQL through `JdbcClient`.
- Passwords are stored as bcrypt hashes. Username uniqueness is enforced by the database, so two simultaneous sign-ups cannot both win.
- Login returns a signed token (JWT, HS256) valid for 24 hours. It is built by hand in `TokenService` to show how the format works; the header is pinned, the signature is compared in constant time, and expiry is checked. A larger product would use a library.
- A wrong password and an unknown username give the same answer, with the same work done, so the API does not reveal which usernames exist.
- The feed uses keyset paging: each page continues just below the last video you saw, so it stays fast and never skips or repeats a video when new ones arrive (OFFSET paging does both).
- Likes and follows have composite primary keys, so a double like or follow is impossible even with two clicks at once. Repeating a request is safe.
- "For you" scores each video as a sum of four signals between 0 and 1: new (halves every 24 hours), popular (likes, capped at 50), from someone you follow, from someone you do not follow. Your sliders multiply the signals; each "less like this" about a creator subtracts 0.5 (up to three times). The "Why am I seeing this?" list shows exactly those terms, so the explanation is the calculation, not a story told afterwards.
- Ranking is a pure Java class (`FeedRanker`) with no database or clock inside, so every rule has a unit test. The database only supplies the newest 200 finished videos you have not hidden.
- Tests run against a real PostgreSQL and a real Redis started by Testcontainers, not in-memory stand-ins.
- The ranked feed is saved as a snapshot per viewer: one Redis list holding the whole ranked order (about 200 entries), read a page at a time with LRANGE. Because every page comes from the same snapshot, a new upload or like cannot shift the pages while you scroll. A viewer's next first page reuses the snapshot for 30 seconds; liking, following, moving a slider or "less like this" makes the next feed rank fresh at once. Every key expires by itself (snapshots after 5 minutes).
- Visitors who are not logged in share one snapshot, which is where the cache helps most.
- Redis holds only copies. If it is down or a snapshot is unreadable, the feed is ranked from PostgreSQL as before; the cache is never the reason the feed fails. This is tested.
- Snapshot entries are written in a small hand-made text format (`SnapshotCodec`) with round-trip tests. Like counts inside a snapshot can be up to 5 minutes old.

## Load test
Seed fake data (200 users, 3,000 videos, 40,000 likes), then measure the feed with and without the cache:

    docker compose exec -T postgres psql -U lumen -d lumen < loadtest/seed.sql
    node loadtest/feed-load.mjs 15 32

Run it once with the cache on, then restart the backend with `mvn spring-boot:run "-Dspring-boot.run.arguments=--lumen.feed.cache-enabled=false"` and run it again. The script prints requests per second, latency percentiles and where pages came from. Remove the fake data with `docker compose exec -T postgres psql -U lumen -d lumen < loadtest/unseed.sql`.
Results depend on your computer; record yours below.

## Limits
Run it on your own machine only (it listens on 127.0.0.1).
Videos uploaded in steps 1 and 2 had no owner, so they are not in the database.
No way to delete a video or an account yet.
The login token is kept in the browser's localStorage; a production app would use an httpOnly cookie.
No limit on failed logins yet.
Set `LUMEN_JWT_SECRET` (32+ characters) anywhere other than your laptop; the built-in default is public.
Failed videos are not retried automatically yet.
The "Following" tab is not cached.
The ranking looks at the newest 200 videos only, and the weights are hand-picked, not learned.
