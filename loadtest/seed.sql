-- Fake data for the load test: 200 users, 3,000 finished videos, about 40,000 likes, follows.
-- Safe to run again: it removes its own earlier rows first (usernames starting with "seed_").
-- The users cannot log in (their password hash is not a real one). The videos have no files,
-- which is fine because the load test only asks for the feed, never for the video bytes.
DELETE FROM users WHERE username LIKE 'seed\_%';

INSERT INTO users (id, username, password_hash)
SELECT gen_random_uuid(), 'seed_u' || n, 'not-a-real-hash'
FROM generate_series(1, 200) AS n;

INSERT INTO videos (id, owner_id, title, content_type, status, uploaded_at)
SELECT gen_random_uuid(),
       (SELECT id FROM users WHERE username = 'seed_u' || (1 + n % 200)),
       'Seed video ' || n, 'video/mp4', 'READY',
       now() - (random() * interval '30 days')
FROM generate_series(1, 3000) AS n;

INSERT INTO likes (user_id, video_id)
SELECT u.id, v.id
FROM (SELECT id FROM users WHERE username LIKE 'seed\_%') u
CROSS JOIN LATERAL (SELECT id FROM videos WHERE title LIKE 'Seed video %' ORDER BY random() LIMIT 200) v
ON CONFLICT DO NOTHING;

INSERT INTO follows (follower_id, followee_id)
SELECT a.id, b.id
FROM (SELECT id FROM users WHERE username LIKE 'seed\_%') a
CROSS JOIN LATERAL (SELECT id FROM users WHERE username LIKE 'seed\_%' ORDER BY random() LIMIT 20) b
WHERE a.id <> b.id
ON CONFLICT DO NOTHING;

SELECT (SELECT count(*) FROM users WHERE username LIKE 'seed\_%') AS users,
       (SELECT count(*) FROM videos WHERE title LIKE 'Seed video %') AS videos,
       (SELECT count(*) FROM likes) AS likes,
       (SELECT count(*) FROM follows) AS follows;
