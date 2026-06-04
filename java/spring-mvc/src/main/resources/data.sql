INSERT INTO users (id, name, email, created_at)
SELECT
	id,
	'user-' || id,
	'user-' || id || '@example.com',
	TIMESTAMPTZ '2024-01-01 00:00:00+00' + (id * INTERVAL '1 second')
FROM generate_series(1, 10000) AS id
ON CONFLICT (id) DO NOTHING;
