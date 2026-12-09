# ClearFeed

A short-video app where viewers control their feed and see why each video appears.

## Step 1 (current): upload and play

Needs JDK 21, Maven, and Node.js 22.12 or newer.

Terminal 1:

    cd backend
    mvn test
    mvn spring-boot:run

Terminal 2:

    cd frontend
    npm install
    npm run dev

Open http://localhost:5173 and upload a short MP4 (H.264) or WebM file, up to 100 MB.

## Roadmap
1. Upload and play  <- here
2. Background processing with FFmpeg (thumbnail, smaller version)
3. Users, PostgreSQL, feed, likes, follows
4. Feed controls and "Why am I seeing this?"
5. Redis, Kafka, resumable uploads, load tests
6. Own workflow engine
7. Container runtime and AI titles and tags

## Decisions so far
- Files and details live on local disk. A database waits until there are users to relate videos to.
- The file's first bytes are checked, not the type the browser declares. This is a basic check, not full validation.
- Details are written after the video, so a listed video always has its file.

## Limits
No login, so run it on your own machine only (the backend listens on 127.0.0.1).
Listing reads every details file, which is fine for a few videos and replaced in step 3.
