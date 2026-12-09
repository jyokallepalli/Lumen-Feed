# Lumen Feed

A short-video app, in progress. Working today: upload, background processing and playback. Planned: feed controls that show why each video appears.

## Run it

Needs JDK 21, Maven, Node.js 22.12 or newer, and **FFmpeg** (step 2 onward).

Install FFmpeg on Windows, then open a *new* terminal and check it:

    winget install Gyan.FFmpeg
    ffmpeg -version

Terminal 1:

    cd backend
    mvn test
    mvn spring-boot:run

Terminal 2:

    cd frontend
    npm install
    npm run dev

Open http://localhost:5173 and upload a short MP4 (H.264) or WebM file, up to 100 MB.
The video shows "Processing..." until its thumbnail and 480p version are ready.

## Roadmap
1. Upload and play (done)
2. Background processing with FFmpeg: thumbnail and 480p version (done)
3. Users, PostgreSQL, feed, likes, follows
4. Feed controls and "Why am I seeing this?"
5. Redis, Kafka, resumable uploads, load tests
6. Own workflow engine
7. Container runtime and AI titles and tags

## Decisions so far
- Files and details live on local disk. A database waits until there are users to relate videos to.
- The file's first bytes are checked, not the type the browser declares. This is a basic check, not full validation.
- Details are written after the video, so a listed video always has its file.
- A video's status (PROCESSING, READY, FAILED) is the job record. After a restart, unfinished videos are picked up again, so a crash loses no work. Step 6 replaces this with a proper engine.
- ffmpeg runs as a separate program with a time limit. Arguments are passed as a list, never through a shell.
- Outputs are written to temporary files and renamed, so a crash never leaves a half-written video that looks finished.

## Limits
No login, so run it on your own machine only (the backend listens on 127.0.0.1).
Listing reads every details file, which is fine for a few videos and replaced in step 3.
Failed videos are not retried automatically yet.
