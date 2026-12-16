// Run with Node and @electric-sql/pglite. Never touches a live support account.
import { readFileSync } from 'node:fs';
import { strict as assert } from 'node:assert';
const { PGlite } = await import(process.env.PGLITE_PATH || '@electric-sql/pglite');
const db = new PGlite();
await db.exec(`
create role anon; create role authenticated; create role service_role;
create table support_tickets(id uuid primary key default gen_random_uuid(),reporter_uuid text,
 ticket_type text,reference_id text,title text,status text default 'OPEN');
create table support_ticket_messages(id uuid primary key default gen_random_uuid(),ticket_id uuid references support_tickets on delete cascade,
 sender_uuid text,message text,created_at timestamptz default now(),is_admin boolean default false);
create function fn_verify_device_token(text,text) returns boolean language sql as $$select $1 in ('tester','other') and $2='test'$$;
create function rpc_create_ticket(text,text,text,text,text) returns uuid language sql as $$
 insert into public.support_tickets(reporter_uuid,ticket_type,reference_id,title) values ($1,$3,$4,$5) returning id$$;
create function rpc_create_ticket_message(uuid,text,text,text,text) returns void language plpgsql as $$
 begin if length($4)>4000 or $4='fail' then raise exception 'failure'; end if;
 insert into public.support_ticket_messages(ticket_id,sender_uuid,message) values ($1,$2,$4); end $$;`);
await db.exec(readFileSync(new URL('../migrations/20261215205129_support_chat_consent_and_edits.sql',import.meta.url),'utf8'));
async function scalar(q,args=[]) { return (await db.query('select '+q+' as result',args)).rows[0].result; }
const share = (body,key='test')=>scalar("rpc_share_ai_chat('tester',$1,'00000000-0000-0000-0000-000000000001','AI help',$2)",[key,body]);
await assert.rejects(share('message','bad'));
await assert.rejects(share('fail'));
assert.equal(await scalar('(select count(*) from support_tickets)'),0);
const id=await share('x'.repeat(4100));
assert.equal(await share('again'),id);
assert.equal(await scalar('(select count(*) from support_ticket_messages)'),2);
const mid=await scalar('(select id from support_ticket_messages where length(message)=100)');
const edit=(who,before)=>scalar("rpc_edit_ticket_message($1,'test',$2,$3,$4,'edited')",[who,id,mid,before]);
assert.equal(await edit('other','x'.repeat(100)),false);
assert.equal(await edit('tester','x'.repeat(100)),true);
assert.equal(await edit('tester','x'.repeat(100)),false);
await scalar("rpc_send_once_media('tester','test',$1,'caption','1234567890123_abcd1234.jpg',repeat('a',43)||'=')",[id]);
assert.equal(await scalar("has_function_privilege('anon','rpc_open_once_media(uuid)','execute')"),false);
const read=()=>scalar("rpc_open_once_media((select id from support_ticket_messages where message like '[[once:%'))");
assert.equal((await read()).object,'1234567890123_abcd1234.jpg');
assert.equal(await read(),null);
const withdraw=(who)=>scalar("rpc_withdraw_ai_ticket($1,'test',$2)",[who,id]);
assert.equal(await withdraw('other'),false);
await db.query("update support_ticket_messages set is_admin=true where id=$1",[mid]);
assert.equal(await withdraw('tester'),false);
await db.query("update support_ticket_messages set is_admin=false where id=$1",[mid]);
assert.equal(await withdraw('tester'),true);
assert.equal(await scalar('(select count(*) from support_ticket_messages)'),0);
await db.close();
console.log('Support lifecycle, retry, rollback, access, edits and single-use media passed');
