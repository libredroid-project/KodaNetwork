-- A retry after a network timeout must never open a second ticket.
create or replace function public.rpc_share_ai_chat(
 p_reporter_uuid text, p_device_token text, p_chat_id uuid, p_title text, p_transcript text
) returns uuid language plpgsql security definer set search_path = '' as $$
declare
  ticket uuid;
  ref text := 'ai:' || p_chat_id;
  chunk_start integer := 1;
begin
  if public.fn_verify_device_token(p_reporter_uuid,p_device_token) is not true
     or p_chat_id is null or p_title !~ '^AI help(: |$)' or p_transcript is null
     or length(btrim(p_transcript)) not between 1 and 76000 then
    raise exception 'Invalid chat';
  end if;
  perform pg_advisory_xact_lock(hashtextextended(p_reporter_uuid || ref, 0));
  select id into ticket from public.support_tickets where reporter_uuid=p_reporter_uuid
    and reference_id=ref and ticket_type='QUESTION' limit 1;
  if found then return ticket; end if;
  ticket := public.rpc_create_ticket(p_reporter_uuid,p_device_token,'QUESTION',ref,p_title);
  while chunk_start <= length(p_transcript) loop
    perform public.rpc_create_ticket_message(ticket,p_reporter_uuid,p_device_token,
           substr(p_transcript,chunk_start,4000),null);
    -- The table default now() is identical across a transaction.
    update public.support_ticket_messages set created_at=clock_timestamp()
      where ticket_id=ticket and created_at=now();
    chunk_start := chunk_start+4000;
  end loop;
  return ticket;
end $$;

-- Only the reporter may withdraw unanswered AI tickets, including legacy empty ones.
create or replace function public.rpc_withdraw_ai_ticket(
 p_reporter_uuid text, p_device_token text, p_ticket_id uuid
) returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if public.fn_verify_device_token(p_reporter_uuid,p_device_token) is not true then
    raise exception 'Not authorized';
  end if;
  perform 1 from public.support_tickets where id=p_ticket_id and reporter_uuid=p_reporter_uuid
    and ticket_type='QUESTION' and title ~ '^AI help(: |$)' for update;
  if not found or exists(select from public.support_ticket_messages where ticket_id=p_ticket_id
      and (is_admin is true or sender_uuid is distinct from p_reporter_uuid)) then return false; end if;
  delete from public.support_tickets where id=p_ticket_id;
  return found;
end $$;

create or replace function public.rpc_edit_ticket_message(
 p_sender_uuid text, p_device_token text, p_ticket_id uuid, p_message_id uuid, p_previous text, p_message text
) returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if public.fn_verify_device_token(p_sender_uuid,p_device_token) is not true
     or p_message is null or length(p_message)>4000 or length(btrim(p_message))=0
     or (p_previous like 'E2E1:%' and p_message not like 'E2E1:%') then
    raise exception 'Invalid edit';
  end if;
  perform 1 from public.support_tickets where id=p_ticket_id and reporter_uuid=p_sender_uuid
    and status not in ('RESOLVED','CLOSED','REJECTED','CLOSE_REQUESTED') for update;
  if not found then return false; end if;
  update public.support_ticket_messages set message=p_message where id=p_message_id
    and ticket_id=p_ticket_id and sender_uuid=p_sender_uuid and is_admin=false
    and message=p_previous and message not like '[[once:%';
  return found;
end $$;

-- Only encrypted bytes go to the upload bucket. The single-use decryption key
-- and random object name never appear in chat history or the attachment column.
create schema if not exists support_private;
revoke all on schema support_private from public, anon, authenticated;
create table if not exists support_private.once_media (
  message_id uuid primary key references public.support_ticket_messages(id) on delete cascade,
  object_name text not null unique,
  secret text not null
);
alter table support_private.once_media enable row level security;
revoke all on table support_private.once_media from public,anon,authenticated;

create or replace function public.rpc_send_once_media(
 p_sender_uuid text, p_device_token text, p_ticket_id uuid, p_message text, p_object text, p_secret text
) returns void language plpgsql security definer set search_path = '' as $$
declare
 marker text := '[[once:' || gen_random_uuid() || ']]';
 mid uuid;
begin
 if public.fn_verify_device_token(p_sender_uuid,p_device_token) is not true
    or p_object is null or p_object !~ '^[0-9]{10,16}_[a-f0-9]{8}[.](jpg|mp4|mov|webm)$'
    or p_secret is null or p_secret !~ '^[a-zA-Z0-9+/]{43}=$' then
   raise exception 'Invalid upload';
 end if;
 perform public.rpc_create_ticket_message(p_ticket_id,p_sender_uuid,p_device_token,marker || coalesce(p_message,''),null);
 select id into strict mid from public.support_ticket_messages where ticket_id=p_ticket_id
   and sender_uuid=p_sender_uuid and message=marker || coalesce(p_message,'');
 insert into support_private.once_media values(mid,p_object,p_secret);
end $$;

create or replace function public.rpc_open_once_media(p_message_id uuid)
returns jsonb language sql security definer set search_path = '' as $$
 delete from support_private.once_media where message_id=p_message_id
 returning jsonb_build_object('object',object_name,'secret',secret);
$$;

revoke all on function public.rpc_open_once_media(uuid) from public, anon, authenticated;
grant execute on function public.rpc_open_once_media(uuid) to service_role;
revoke all on function public.rpc_share_ai_chat(text,text,uuid,text,text),
 public.rpc_withdraw_ai_ticket(text,text,uuid),public.rpc_edit_ticket_message(text,text,uuid,uuid,text,text),
 public.rpc_send_once_media(text,text,uuid,text,text,text) from public;
grant execute on function public.rpc_share_ai_chat(text,text,uuid,text,text),
 public.rpc_withdraw_ai_ticket(text,text,uuid),public.rpc_edit_ticket_message(text,text,uuid,uuid,text,text),
 public.rpc_send_once_media(text,text,uuid,text,text,text) to anon,authenticated;
