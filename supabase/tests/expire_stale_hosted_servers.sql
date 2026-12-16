-- SPDX-License-Identifier: GPL-3.0-only
-- Run after the migration in a disposable database. Exercise the actual
-- scheduled statement against a temporary table, never customer rows.
BEGIN;
CREATE TEMP TABLE heartbeat_fixture (
  host text PRIMARY KEY, server_version varchar(200), online_players integer,
  last_online timestamptz, created_at timestamptz DEFAULT now(), kodadash_token text DEFAULT 'fixture'
);
INSERT INTO heartbeat_fixture (host, server_version, online_players, last_online) VALUES
  ('stopped', '1.12.2 | Alex,Sam', 2, now() - interval '62 seconds'),
  ('live', '1.20.1 | Sam', 1, now() - interval '12 seconds'),
  ('command', 'CMD:RESTART', 2, now() - interval '1 day'),
  ('sleep', 'HIBERNATED', 0, now() - interval '1 day'),
  ('deleted', 'DELETED', 0, now() - interval '1 day'),
  ('deleted_old', '1.8', 0, now() - interval '1 day'),
  ('offline', 'OFFLINE|1.16.5', 0, now() - interval '1 day'),
  ('new', '1.21.1', 0, null),
  ('returning', '1.12.2', 0, now() - interval '1 day');
INSERT INTO heartbeat_fixture (host, server_version, online_players, created_at)
  VALUES ('never-reported','1.8.8',1,now() - interval '5 days');
DO $test$
DECLARE
  job text;
  stamp text;
  affected int;
  last_seen timestamptz;
BEGIN
  SELECT command INTO STRICT job FROM cron.job WHERE jobname = 'koda-expire-server-heartbeats';
  IF position('UPDATE public.koda_servers' IN job) = 0 THEN
    RAISE EXCEPTION 'Unexpected expiry statement';
  END IF;
  job := replace(job, 'UPDATE public.koda_servers', 'UPDATE pg_temp.heartbeat_fixture');
  SELECT pg_get_triggerdef(oid) INTO STRICT stamp FROM pg_trigger
    WHERE tgrelid = 'public.koda_servers'::regclass AND tgname = 'koda_stamp_server_heartbeat';
  EXECUTE replace(stamp, ' ON public.koda_servers ', ' ON pg_temp.heartbeat_fixture ');
  SELECT last_online INTO last_seen FROM heartbeat_fixture WHERE host = 'stopped';
  UPDATE heartbeat_fixture SET last_online = now() - interval '1 hour' WHERE host = 'returning';
  EXECUTE job;
  GET DIAGNOSTICS affected = ROW_COUNT;
  IF affected <> 2 OR NOT EXISTS (
    SELECT FROM heartbeat_fixture WHERE host = 'stopped' AND last_online = last_seen
      AND server_version = 'OFFLINE|1.12.2' AND online_players = 0 AND kodadash_token = 'fixture'
  ) OR NOT EXISTS (
    SELECT FROM heartbeat_fixture WHERE host = 'never-reported' AND server_version = 'OFFLINE|1.8.8'
  ) THEN RAISE EXCEPTION 'Incorrect expiry or unexpected change to protected rows'; END IF;
  EXECUTE job;
  GET DIAGNOSTICS affected = ROW_COUNT;
  IF affected <> 0 THEN RAISE EXCEPTION 'Expiry must be idempotent'; END IF;
  UPDATE heartbeat_fixture SET server_version = '1.12.2', last_online = now() + interval '1 day'
    WHERE host = 'stopped';
  EXECUTE job;
  IF NOT EXISTS (SELECT FROM heartbeat_fixture WHERE host = 'stopped'
      AND server_version = '1.12.2' AND abs(extract(epoch FROM last_online - now())) < 5)
  THEN RAISE EXCEPTION 'A fresh report must immediately restore online status using DB time'; END IF;
END;
$test$;
ROLLBACK;
