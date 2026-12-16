-- SPDX-License-Identifier: GPL-3.0-only
-- Android sends a status report every 10 seconds for each running server.
-- A killed process cannot send a final report. Use the database clock so a
-- phone with the wrong time cannot keep a server online (or offline) forever.
CREATE OR REPLACE FUNCTION public.koda_stamp_server_heartbeat()
RETURNS trigger LANGUAGE plpgsql SET search_path = '' AS $$
BEGIN
  NEW.last_online := statement_timestamp();
  RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION public.koda_stamp_server_heartbeat() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS koda_stamp_server_heartbeat ON public.koda_servers;
CREATE TRIGGER koda_stamp_server_heartbeat
  BEFORE UPDATE OF last_online ON public.koda_servers
  FOR EACH ROW WHEN (
    NEW.last_online IS NOT NULL AND NEW.last_online IS DISTINCT FROM OLD.last_online
    AND NEW.server_version NOT IN ('', 'DELETED', 'HIBERNATED')
    AND NEW.server_version NOT LIKE 'CMD:%' AND NEW.server_version NOT LIKE 'OFFLINE%'
  )
  EXECUTE FUNCTION public.koda_stamp_server_heartbeat();

-- Named schedules are updated in place. The command is a single conditional
-- UPDATE, so a concurrent fresh heartbeat or command wins the row recheck.
-- Preserve last_online (also used for hibernation), ports and credentials.
DO $migration$
DECLARE
  version_limit integer;
  cadence text;
BEGIN
  SELECT character_maximum_length INTO version_limit
    FROM information_schema.columns
   WHERE table_schema = 'public' AND table_name = 'koda_servers' AND column_name = 'server_version';
  SELECT CASE WHEN split_part(extversion, '.', 1)::int > 1 OR split_part(extversion, '.', 2)::int >= 5
              THEN '15 seconds' ELSE '* * * * *' END
    INTO cadence FROM pg_extension WHERE extname = 'pg_cron';
  IF cadence IS NULL THEN
    RAISE EXCEPTION 'Enable Supabase Cron (pg_cron) before installing server heartbeat expiry';
  END IF;
  PERFORM cron.schedule('koda-expire-server-heartbeats', cadence, format($job$
    UPDATE public.koda_servers
       SET server_version = left('OFFLINE|' || btrim(split_part(server_version, '|', 1)), %s),
           online_players = 0
     WHERE coalesce(last_online, created_at, '-infinity'::timestamptz)
             <= statement_timestamp() - interval '60 seconds'
       AND left(host, 8) <> 'deleted_'
       AND btrim(server_version) NOT IN ('', 'DELETED', 'HIBERNATED')
       AND server_version NOT LIKE 'CMD:%%'
       AND server_version NOT LIKE 'OFFLINE%%'
  $job$, coalesce(version_limit, 2147483647)));
END;
$migration$;
