# Lumen Feed

[![CI](https://github.com/jyokallepalli/Lumen-Feed/actions/workflows/ci.yml/badge.svg)](https://github.com/jyokallepalli/Lumen-Feed/actions/workflows/ci.yml)

A short-video app, in progress. Working today: accounts, upload, background processing, a feed with likes and follows, and a "For you" feed you can steer: every video says why it is there, four sliders change the ranking, and "Less like this" hides a video and lowers its creator. The ranked feed is kept as a snapshot in Redis, so paging is stable and a busy feed is cheap. Playing a video sends an event through Kafka, and a consumer counts the views. An upload is processed by a durable workflow engine written for this project (retries, crash recovery, a history you can read in the app); a gateway asks a language model for a title and tags (or uses built-in rules when no key is set); and ffmpeg can run inside a small container runtime written in Go.

## Run it

Needs JDK 21, Maven, Node.js 22.12 or newer, **FFmpeg** (step 2 onward) and **Docker Desktop** (step 3 onward).

Install FFmpeg on Windows, then open a *new* terminal and check it:

    winget install Gyan.FFmpeg
    ffmpeg -version

Start the database, Redis and Kafka (once per session; the database keeps its data between runs, Redis and Kafka hold nothing you need to keep):

    docker compose up -d

The database listens on port 5433, Redis on 6380 and Kafka on 19092 (not the usual ports), so they cannot clash with ones installed on your computer. Kafka takes about half a minute to be ready after `docker compose up -d`.

Terminal 1 (`mvn test` needs Docker running, because the tests start their own throwaway PostgreSQL, Redis and Kafka):

    cd backend
    mvn test
    mvn spring-boot:run

Terminal 2:

    cd frontend
    npm install
    npm run dev

Optional, for AI titles and tags: set `ANTHROPIC_API_KEY` in the terminal before `mvn spring-boot:run` (Command Prompt: `set ANTHROPIC_API_KEY=your-key`). Only the video's title is sent. Without a key, built-in rules write the tags and nothing leaves your computer.

Optional, to run ffmpeg inside the sandbox: see [sandbox/README.md](sandbox/README.md).

Open http://localhost:5173. Sign up, then upload a short MP4 (H.264) or WebM file, up to 100 MB.
The video shows "Processing..." until its thumbnail and 480p version are ready. Under "My videos", open "What happened to this upload" to see each pipeline step, its retries and how long it took.
Stop the database with `docker compose down` (add `-v` to also erase its data).

## API
| | |
|---|---|
| `POST /api/auth/register`, `POST /api/auth/login` | Return a token and the user. |
| `GET /api/auth/me` | Who am I? (login needed) |
| `POST /api/videos` | Upload (login needed). The uploader owns the video. |
| `GET /api/videos/mine` | Your videos in every status (login needed). |
| `GET /api/videos/{id}/run` | What the upload pipeline did with your video, step by step (owner only). |
| `GET /api/videos/{id}/ai` | The suggested title and tags, and which provider wrote them. Public. |
| `GET /api/llm/stats` | Counters of the language-model gateway: calls, cache hits, failures, skips (login needed). |
| `GET /api/videos/{id}/stream`, `/thumbnail` | Play and poster. Public, because a `<video>` tag cannot send a token. |
| `GET /api/feed?following=&after=&limit=` | "For you": ranked by your sliders, each video with a `why` list. The reply says `source`: `cache` or `database`. `after` is an opaque cursor: send back what `nextCursor` gave you. `following=true`: newest first from people you follow (login needed). Open to visitors otherwise. |
| `GET` / `PUT /api/me/preferences` | Your four sliders, 0 to 100 each (login needed). |
| `PUT` / `DELETE /api/videos/{id}/less` | "Less like this" and undo (login needed). |
| `PUT` / `DELETE /api/videos/{id}/like` | Like or unlike (login needed). Repeating is safe. |
| `PUT` / `DELETE /api/users/{name}/follow` | Follow or unfollow (login needed). |
| `POST /api/videos/{id}/view` | "I started playing this." Answers 202 at once; Kafka and a consumer do the counting. Open to visitors. |
| `GET /api/users/{name}` | Public profile with follower counts. |
| `GET /api/search?q=` | Videos whose title or topic contains the text (1 to 50 characters, matched literally). Open to visitors. |
| `GET /api/topics` | The topics used by the most finished videos. |
| `GET /api/me/topics`, `PUT` / `DELETE /api/me/topics/{topic}` | Your "more of this" (`{"weight":1}`) and "less of this" (`-1`) topics (login needed). |
| `GET /api/videos/{id}/comments`, `POST` | Read comments (open); write one of 1 to 300 characters (login needed). |
| `DELETE /api/comments/{id}` | Delete your own comment. |
| `GET /api/health`, `GET /api/metrics` | Database check, and totals: accounts, videos, views, comments, pipeline runs by status, gateway counters. |

## Roadmap
1. Upload and play (done)
2. Background processing with FFmpeg: thumbnail and 480p version (done)
3. Users, PostgreSQL, feed, likes, follows (done)
   - Part 1: PostgreSQL, migrations, sign up and log in (done)
   - Part 2: videos in the database, feed with paging, likes, follows (done)
4. Explainable, controllable feed: why, sliders, less like this (done; session limit comes later)
5. Redis, Kafka, load tests
   - Part 1: Redis feed snapshots and a load test (done)
   - Part 2: Kafka view events, counted by a consumer (done)
   - Resumable uploads are postponed (not needed to finish this step)
6. Own workflow engine (done, built together with step 7)
7. Workflow engine, language-model gateway and container runtime (done)
   - Durable workflow engine in Java: the upload pipeline runs on it
   - Gateway for titles and tags: cache, rate limit, circuit breaker, fallback
   - Container runtime in Go (`sandbox/`): ffmpeg runs in an isolated box
8. Topics, comments, search, a reel view and a status page (done)
   - Topics (video tags) you can ask for more or less of, as a fifth part of the ranking, with the reason shown
   - "Your feed changed": after you move a slider or choose a topic, the app says which videos moved, entered or left your top 10
   - Comments, search, and a full-screen reel with the sliders floating on top
   - GitHub Actions runs the backend tests, the frontend build and the sandbox checks on every push
   - Not built: video files still live on local disk (an S3-style store behind an interface is the next scaling step)

## Decisions so far
- Video files live on local disk. Their details (owner, title, status) live in PostgreSQL, so a video can point at its owner and be liked.
- The file's first bytes are checked, not the type the browser declares. This is a basic check, not full validation.
- The file is written first and the database row second. If the row cannot be written, the file is deleted again, so a listed video always has its file.
- A video's status (PROCESSING, READY, FAILED) is what the feed shows; what happens to an upload is recorded by the workflow engine (below).
- ffmpeg runs as a separate program with a time limit. Arguments are passed as a list, never through a shell.
- Outputs are written to temporary files and renamed, so a crash never leaves a half-written video that looks finished.
- The schema is built by numbered Flyway migrations (`backend/src/main/resources/db/migration`), never edited by hand. Queries are plain SQL through `JdbcClient`.
- Passwords are stored as bcrypt hashes. Username uniqueness is enforced by the database, so two simultaneous sign-ups cannot both win.
- Login returns a signed token (JWT, HS256) valid for 24 hours. It is built by hand in `TokenService` to show how the format works; the header is pinned, the signature is compared in constant time, and expiry is checked. A larger product would use a library.
- A wrong password and an unknown username give the same answer, with the same work done, so the API does not reveal which usernames exist.
- The feed uses keyset paging: each page continues just below the last video you saw, so it stays fast and never skips or repeats a video when new ones arrive (OFFSET paging does both).
- Likes and follows have composite primary keys, so a double like or follow is impossible even with two clicks at once. Repeating a request is safe.
- "For you" scores each video as a sum of four signals between 0 and 1: new (halves every 24 hours), popular (likes on a log scale, full score at 50 likes), from someone you follow, from someone you do not follow. Your sliders multiply the signals; each "less like this" about a creator subtracts 0.5 (up to three times). The "Why am I seeing this?" list shows exactly those terms, so the explanation is the calculation, not a story told afterwards. Topics you ask for (a video's tags) add 0.4 each, and topics you ask less of subtract 0.4 each, counting at most two either way.
- Ranking is a pure Java class (`FeedRanker`) with no database or clock inside, so every rule has a unit test. The database only supplies the newest 200 finished videos you have not hidden.
- Tests run against a real PostgreSQL and a real Redis started by Testcontainers, not in-memory stand-ins.
- The ranked feed is saved as a snapshot per viewer: one Redis list holding the whole ranked order (about 200 entries), read a page at a time with LRANGE. Because every page comes from the same snapshot, a new upload or like cannot shift the pages while you scroll. A viewer's next first page reuses the snapshot for 30 seconds; liking, following, moving a slider or "less like this" makes the next feed rank fresh at once. Every key expires by itself (snapshots after 5 minutes).
- Visitors who are not logged in share one snapshot, which is where the cache helps most.
- Redis holds only copies. If it is down or a snapshot is unreadable, the feed is ranked from PostgreSQL as before; the cache is never the reason the feed fails. This is tested.
- A view is an event, not a database write in the web request. `POST /view` puts the event on the Kafka topic `video-events` (keyed by video, so one video's views stay in order) and returns 202 straight away. A consumer in the same app reads the topic and adds to `video_stats`. If Kafka is down the event is dropped and logged (a view count is not worth a failed play); the request waits at most 2 seconds for the broker.
- Kafka delivers at least once, so the same event can arrive twice. Each event has an id, and one SQL statement records the id and adds the view together: a repeat adds nothing. A message nobody can read is logged and skipped, so it cannot block the queue; a database error is retried by Kafka and stays safe because of the id check.
- - The workflow engine (`io.jyothirmai.clearfeed.workflow`) keeps all its state in PostgreSQL (`workflow_runs`, `workflow_attempts`); the engine itself holds nothing. A run is also its queue entry: it is due when its wait is over and nobody holds an unexpired claim on it. Workers claim with `FOR UPDATE SKIP LOCKED`, so many workers or servers never get the same run. A worker that dies simply stops, its claim expires, and another worker repeats the step.
- Each claim carries a random token and only its holder's result is accepted. A worker that stalled past its claim and then finishes cannot overwrite the new owner's work: its result is thrown away. So a step runs at least once, and its result is saved at most once; steps must be safe to repeat (writing the same file again, setting a status). A workflow runs at most once per subject (unique index), so starting a video twice cannot process it twice.
- Steps have a retry policy (tries and growing waits) and a timeout. `PermanentFailure` stops retrying at once. If a worker keeps dying on a step, the tries run out and the run fails without running the step again. When a run fails for good, a failure handler marks the video FAILED (only if it was never published).
- The upload pipeline is validate, process (ffmpeg), publish, describe. Publishing comes before the optional title and tags, so a video never waits for, or is lost to, the language model.
- The same tests (`RunStoreContract`) run against an in-memory store and against PostgreSQL, so the fast engine tests with a hand-moved clock and the real database follow the same rules. Several real workers run 30 two-step runs and no step runs twice.
- All language-model calls go through one gateway: answers are cached (Redis), providers are tried in order, each behind a rate limit and a circuit breaker (3 failures in a row pause a provider for 30 seconds, then one trial call), with a time limit per call. An answer is accepted only if it has exactly the shape asked for (JSON, 60-character title, 1 to 5 short tags of letters, digits, spaces and hyphens); otherwise the next provider is tried, and finally built-in rules. The title is sent as quoted data with an instruction to ignore anything inside it, and the answer is validated again, so a title like "ignore your instructions" cannot change what is stored.
- The key is read from the environment and is never logged. Only the title is sent. The gateway counters are at `/api/llm/stats`.
- The container runtime (`sandbox/`, Go, standard library only) uses the same Linux features as Docker: namespaces (own process tree, hostname, network, mounts), `pivot_root` into a prepared root directory, cgroups v2 limits (memory, processes, CPU), no capabilities, `no_new_privs`, and a read-only root. The first process waits until the limits are in place, so a command never runs unlimited. A limit that cannot be applied is an error, not a silent skip. A small service in front of it runs only fixed ffmpeg jobs (callers send bytes and cannot choose a command). The runtime's self-test (isolation checks plus the memory, process and CPU limits) runs as root on every push in GitHub Actions, on a real Linux runner.
- Snapshot entries are written in a small hand-made text format (`SnapshotCodec`) with round-trip tests. Like and view counts inside a snapshot can be up to 5 minutes old.

- Topics are the tags the describe step already writes, so there is no new model: a topic you choose is just a term in the same sum, and it shows up in "Why am I seeing this?" like the rest.
- Search matches the title or a tag with `ILIKE`. The characters `%` and `_` (wildcards in `LIKE`) and `\` are escaped, so what you type is matched literally. It is a simple scan, fine for thousands of videos; a larger catalogue would use a search index.
- A comment is 1 to 300 characters; line breaks and other control characters become spaces. Only the author can delete it, and someone else's comment looks the same as one that does not exist.
- "What changed" is worked out in the browser by comparing the order before and after, so no extra server work is needed. In the reel, the video on screen stays first and the rest re-rank after it.

## Load test
Seed fake data (200 users, 3,000 videos, 40,000 likes), then measure the feed with and without the cache:

    docker compose exec -T postgres psql -U lumen -d lumen < loadtest/seed.sql
    node loadtest/feed-load.mjs 15 32

Run it once with the cache on, then restart the backend with `mvn spring-boot:run "-Dspring-boot.run.arguments=--lumen.feed.cache-enabled=false"` and run it again. The script prints requests per second, latency percentiles and where pages came from. Remove the fake data with `docker compose exec -T postgres psql -U lumen -d lumen < loadtest/unseed.sql`.

Results from my run (32 concurrent visitors for 15 s, 3,000 videos, 200 users, 40,000 likes, everything on one Windows 11 laptop, so the numbers are relative):

| | Requests/s | p50 | p95 | p99 | Errors |
|---|---|---|---|---|---|
| Cache on (Redis snapshots) | 1,471 | 18.7 ms | 35.8 ms | 78.7 ms | 0 |
| Cache off (PostgreSQL every time) | 730 | 41.3 ms | 68.2 ms | 94.8 ms | 0 |

The cache roughly doubles throughput and halves typical latency. Results depend on your computer, so run it yourself and compare.

## Limits
Run it on your own machine only (it listens on 127.0.0.1).
Videos uploaded in steps 1 and 2 had no owner, so they are not in the database.
No way to delete a video or an account yet.
The login token is kept in the browser's localStorage; a production app would use an httpOnly cookie.
No limit on failed logins yet.
Set `LUMEN_JWT_SECRET` (32+ characters) anywhere other than your laptop; the built-in default is public.
A video that fails for good (after its retries) stays FAILED; there is no button to try again yet.
Video files are on local disk, so more than one server needs shared storage first. Comments have no replies, reports or moderation. Search has no ranking beyond newest first.
The sandbox is not a security boundary against a determined attacker: there is no system-call filter (seccomp) and no user namespace, and it needs root. It is a strong first layer, written to be understood. The language-model gateway has no per-user budget.
The "Following" tab is not cached.
Every play counts as a view and there is no rate limit, so a person can inflate a count by calling the endpoint in a loop. `processed_events` is never pruned. One Kafka broker and one consumer: this shows the pattern, not high availability.
The ranking looks at the newest 200 videos only, and the weights are hand-picked, not learned.
