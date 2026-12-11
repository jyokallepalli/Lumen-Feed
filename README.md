# Lumen Feed

A short-video app, in progress. Working today: accounts, upload, background processing, a feed with likes and follows. Planned: feed controls that show why each video appears.

## Run it

Needs JDK 21, Maven, Node.js 22.12 or newer, **FFmpeg** (step 2 onward) and **Docker Desktop** (step 3 onward).

Install FFmpeg on Windows, then open a *new* terminal and check it:

    winget install Gyan.FFmpeg
    ffmpeg -version

Start the database (once per session; the data is kept between runs):

    docker compose up -d

The database listens on port 5433 (not the usual 5432), so it cannot clash with a PostgreSQL installed on your computer.

Terminal 1 (`mvn test` needs Docker running, because the tests start their own throwaway PostgreSQL):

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
| `GET /api/feed?following=&after=&limit=` | Finished videos, newest first, with like counts. Open to visitors; `following=true` needs a login. |
| `PUT` / `DELETE /api/videos/{id}/like` | Like or unlike (login needed). Repeating is safe. |
| `PUT` / `DELETE /api/users/{name}/follow` | Follow or unfollow (login needed). |
| `GET /api/users/{name}` | Public profile with follower counts. |

## Roadmap
1. Upload and play (done)
2. Background processing with FFmpeg: thumbnail and 480p version (done)
3. Users, PostgreSQL, feed, likes, follows (done)
   - Part 1: PostgreSQL, migrations, sign up and log in (done)
   - Part 2: videos in the database, feed with paging, likes, follows (done)
4. Feed controls and "Why am I seeing this?"
5. Redis, Kafka, resumable uploads, load tests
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
- Feed ordering is simply newest first for now. Step 4 replaces it with a ranking you can control and explain.
- Tests run against a real PostgreSQL started by Testcontainers, not an in-memory stand-in.

## Limits
Run it on your own machine only (it listens on 127.0.0.1).
Videos uploaded in steps 1 and 2 had no owner, so they are not in the database.
No way to delete a video or an account yet.
The login token is kept in the browser's localStorage; a production app would use an httpOnly cookie.
No limit on failed logins yet.
Set `LUMEN_JWT_SECRET` (32+ characters) anywhere other than your laptop; the built-in default is public.
Failed videos are not retried automatically yet.
