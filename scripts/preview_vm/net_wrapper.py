#!/usr/bin/python3
"""Inside the existing bwrap network namespace only. Local slirp reaches this one socket, never the host LAN."""
import asyncio, os, signal, sys
from pathlib import Path

async def pump(r,w):
    while b:=await r.read(65536):w.write(b);await w.drain()
    if w.can_write_eof():w.write_eof()

active=0
async def bridge(r,w):
    global active
    if active>=16:w.close();return
    active+=1;u=None;tasks=[]
    try:
        rr,u=await asyncio.open_unix_connection('/netgate/downloads.sock');tasks=[asyncio.create_task(pump(r,u)),asyncio.create_task(pump(rr,w))];await asyncio.wait_for(asyncio.gather(*tasks),240)
    except (OSError,asyncio.TimeoutError):pass
    finally:
        for t in tasks:
            if not t.done():t.cancel()
        if u:u.close()
        w.close();active-=1

async def main():
    if sys.argv[1]!='/usr/bin/qemu-system-x86_64' or Path('/proc/net/route').read_text().splitlines()[1:] or {l.split(':')[0].strip() for l in Path('/proc/net/dev').read_text().splitlines()[2:]}!={'lo'}:raise SystemExit('Isolated namespace required')
    server=await asyncio.start_server(bridge,'127.0.0.1',3128);q=await asyncio.create_subprocess_exec(*sys.argv[1:]);loop=asyncio.get_running_loop()
    for sig in (signal.SIGTERM,signal.SIGINT,signal.SIGHUP):loop.add_signal_handler(sig,lambda:q.terminate() if q.returncode is None else None)
    async with server:return await q.wait()
if __name__=='__main__':raise SystemExit(asyncio.run(main()))
