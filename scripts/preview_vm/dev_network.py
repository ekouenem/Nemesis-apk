#!/usr/bin/env python3
"""Opt-in development egress. No general route, upstream auth, cookies, proxy log, or TLS interception.
One private UNIX socket for the isolated VM bridge, one loopback ADB reverse for Android.
"""
import asyncio, contextlib, ipaddress, os, socket, ssl, stat, struct, sys
from pathlib import Path
from urllib.parse import urlsplit

# Exact hostnames only; no arbitrary user repositories, host aliases, accounts or wildcard CDNs.
SITES=frozenset('dl-cdn.alpinelinux.org www.alpinelinux.org deb.debian.org security.debian.org docs.python.org pypi.org files.pythonhosted.org registry.npmjs.org example.org example.com'.split())
LIMIT=12; active=0; TLS=ssl.create_default_context()

def destination(authority):
    name,colon,port=authority.lower().rpartition(':')
    if not colon or port!='443' or name not in SITES:raise ValueError('destination')
    return name

def server_name(buf):
    i=0
    def take(n):
        nonlocal i
        if i+n>len(buf):raise ValueError('hello')
        v=buf[i:i+n];i+=n;return v
    def number(n):return int.from_bytes(take(n),'big')
    take(34);take(number(1));take(number(2));take(number(1));size=number(2);end=i+size
    if end!=len(buf):raise ValueError('hello')
    names=[]
    while i<end:
        t=number(2);data=take(number(2))
        if t!=0:continue
        if len(data)<5 or int.from_bytes(data[:2],'big')!=len(data)-2:raise ValueError('sni')
        j=2
        while j<len(data):
            if j+3>len(data):raise ValueError('sni')
            k=data[j];s=int.from_bytes(data[j+1:j+3],'big');j+=3
            if not s or j+s>len(data):raise ValueError('sni')
            if k==0:names.append(data[j:j+s].decode('ascii').lower())
            j+=s
    if len(names)!=1 or names[0] not in SITES:raise ValueError('sni')
    return names[0]

async def hello(reader,name):
    wire=bytearray();body=bytearray()
    while len(wire)<67584:
        h=await reader.readexactly(5);n=int.from_bytes(h[3:],'big')
        if h[0]!=22 or h[1]!=3 or not 0<n<=16384:raise ValueError('tls')
        b=await reader.readexactly(n);wire.extend(h+b);body.extend(b)
        if len(body)<4:continue
        n=int.from_bytes(body[1:4],'big')
        if body[0]!=1 or n>65535:raise ValueError('hello')
        if len(body)>=n+4:
            if server_name(body[4:4+n])!=name:raise ValueError('sni')
            return wire
    raise ValueError('hello')

async def connect(name,verified=False):
    if name not in SITES:raise ValueError('destination')
    rows=await asyncio.wait_for(asyncio.get_running_loop().getaddrinfo(name,443,family=socket.AF_INET,type=socket.SOCK_STREAM),7)
    ips=list(dict.fromkeys(r[4][0] for r in rows));
    if not ips or not all(ipaddress.IPv4Address(a).is_global and not ipaddress.IPv4Address(a).is_multicast for a in ips):raise ValueError('address')
    for addr in ips[:3]:
        try:return await asyncio.wait_for(asyncio.open_connection(addr,443,ssl=TLS if verified else None,server_hostname=name if verified else None),7)
        except ssl.SSLError:raise
        except OSError:continue
    raise OSError('upstream')

async def copy(r,w,limit):
    total=0
    while True:
        b=await asyncio.wait_for(r.read(65536),60)
        if not b:
            if w.can_write_eof():w.write_eof()
            return
        total+=len(b)
        if total>limit:raise ValueError('limit')
        w.write(b);await w.drain()

async def client(r,w):
    global active
    if active>=LIMIT:w.close();return
    active+=1;up=None;tasks=[];begun=False
    try:
        h=await asyncio.wait_for(r.readuntil(b'\r\n\r\n'),7)
        if len(h)>16384:raise ValueError('header')
        lines=h[:-4].split(b'\r\n');method,raw,v=lines[0].decode('ascii').split(' ')
        if v not in ('HTTP/1.0','HTTP/1.1') or len(raw)>4096 or any(ord(c)<33 or ord(c)>126 or c=='\\' for c in raw):raise ValueError('request')
        if method=='CONNECT':
            name=destination(raw);w.write(b'HTTP/1.1 200 Connection Established\r\n\r\n');await w.drain();begun=True
            prefix=await asyncio.wait_for(hello(r,name),8);source,up=await connect(name);up.write(prefix);await up.drain()
            tasks=[asyncio.create_task(copy(r,up,1024**2)),asyncio.create_task(copy(source,w,80*1024**2))];await asyncio.wait_for(asyncio.gather(*tasks),220)
        else:
            # Some package clients issue an absolute-form GET instead of CONNECT. Always fetch by verified HTTPS.
            u=urlsplit(raw)
            if method not in ('GET','HEAD') or u.scheme not in ('http','https') or u.hostname not in SITES or u.netloc.lower()!=u.hostname or u.fragment or u.query or not u.path.startswith('/') or u.path.startswith('//'):raise ValueError('url')
            source,up=await connect(u.hostname,True);up.write(f'{method} {u.path} HTTP/1.1\r\nHost: {u.hostname}\r\nUser-Agent: NEMESIS-development\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n'.encode('ascii'));await up.drain();begun=True;await asyncio.wait_for(copy(source,w,80*1024**2),220)
    except (OSError,EOFError,ValueError,asyncio.LimitOverrunError,asyncio.TimeoutError):
        if not begun:
            with contextlib.suppress(Exception):w.write(b'HTTP/1.1 403 Destination unavailable in preview\r\nContent-Length: 0\r\nConnection: close\r\n\r\n');await w.drain()
    finally:
        for t in tasks:
            if not t.done():t.cancel()
        for s in (up,w):
            if s is not None:s.close()
        active-=1

async def main(directory):
    os.umask(0o077);d=Path(directory).resolve(strict=True);s=d/'downloads.sock';owner=d.stat()
    if owner.st_uid!=os.getuid() or stat.S_IMODE(owner.st_mode)&0o077 or s.exists():raise SystemExit('Dossier privé vide requis')
    unix=await asyncio.start_unix_server(client,path=str(s),limit=16400);os.chmod(s,0o600)
    try:
        phone=await asyncio.start_server(client,'127.0.0.1',38689,limit=16400)
        async with unix,phone:
            print('Accès de développement privé prêt.',flush=True);await asyncio.gather(unix.serve_forever(),phone.serve_forever())
    finally:s.unlink(missing_ok=True)
if __name__=='__main__':asyncio.run(main(sys.argv[1]))
