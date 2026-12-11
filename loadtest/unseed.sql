-- Removes everything seed.sql added (videos, likes and follows go with the users).
DELETE FROM users WHERE username LIKE 'seed\_%';
