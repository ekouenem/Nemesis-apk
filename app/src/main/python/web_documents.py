"""Read-only public documents, shared by Android and the debug preview reader.
Never forwards user headers, cookies, proxy settings or credentials; pin each validated DNS result.
"""
import http.client
import ipaddress
import re
import socket
import ssl
import time
from html.parser import HTMLParser
from urllib.parse import quote, urljoin, urlsplit, urlunsplit

import certifi

BYTE_LIMIT=1024*1024
TEXT_LIMIT=16000
UA='NEMESIS-Android/0.2 (+https://github.com/ekouenem/Nemesis-apk)'
_SECRETS=re.compile(r'(?:\b(?:thk_live_|ghp_|github_pat_|sk-live-)[a-z0-9_-]{8,}|\bbearer\s+\S{8,})',re.I)


def public_url(url):
    if not isinstance(url,str) or len(url)>3000 or any(ord(c)<33 or ord(c)==127 or c=='\\' for c in url) or _SECRETS.search(url):
        raise ValueError('Adresse de page invalide ou sensible.')
    u=urlsplit(url)
    if u.scheme!='https' or not u.hostname or u.username is not None or u.password is not None or u.port not in (None,443):
        raise ValueError('URL HTTPS publique sans identifiants requise (port 443).')
    host=u.hostname.rstrip('.').encode('idna').decode('ascii').lower()
    if (not re.fullmatch(r'(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,62}',host) or
        host.endswith(('.local','.internal','.localhost','.localdomain','.onion','.app.github.dev','.githubpreview.dev','.e2b.app'))):
        raise ValueError('Nom DNS public requis ; réseaux privés et points d’accès à la démo exclus.')
    path=quote(u.path or '/',safe="/%:@!$&'()*+,;=-._~")
    query=quote(u.query,safe="/%?:@!$&'()*+,;=-._~")
    return urlunsplit(('https',host,path,query,''))


def _addresses(host):
    addrs=socket.getaddrinfo(host,443,type=socket.SOCK_STREAM)
    def allowed(addr):
        ip=ipaddress.ip_address(addr[4][0].split('%')[0]); v4=getattr(ip,'ipv4_mapped',None)
        if v4: return False
        if not ip.is_global or ip.is_multicast or ip.is_reserved or ip.is_unspecified or str(ip)=='168.63.129.16': return False
        if ip.version==6 and (ip.sixtofour or ip.teredo or ip in ipaddress.ip_network('64:ff9b::/96') or ip in ipaddress.ip_network('64:ff9b:1::/48')):return False
        return True
    if not addrs or not all(allowed(a) for a in addrs): raise ValueError('Destination privée ou réservée refusée.')
    return addrs


def _document(url, *, limit=BYTE_LIMIT, allow_partial=False, deadline=None):
    deadline=deadline or time.monotonic()+15; current=public_url(url); visited=set()
    context=ssl.create_default_context(cafile=certifi.where())
    for _ in range(4):
        if current in visited:raise ValueError('Boucle de redirection.')
        visited.add(current);u=urlsplit(current); host=u.hostname; addresses=_addresses(host)
        class Pinned(http.client.HTTPSConnection):
            def connect(self):
                for family,kind,proto,_,address in addresses:
                    left=deadline-time.monotonic()
                    if left<=0:break
                    sock=socket.socket(family,kind,proto)
                    try:
                        sock.settimeout(min(left,5));sock.connect(address);self.sock=context.wrap_socket(sock,server_hostname=host);return
                    except ssl.SSLCertVerificationError: sock.close();raise
                    except OSError: sock.close()
                raise ValueError('Connexion HTTPS indisponible.')
        conn=Pinned(host,443,timeout=8,context=context)
        try:
            conn.request('GET',u.path+('?' + u.query if u.query else ''),headers={'User-Agent':UA,'Accept-Encoding':'identity','Accept':'text/html, text/plain, application/xml, application/json, */*;q=0.1'})
            r=conn.getresponse()
            if r.status in (301,302,303,307,308):
                target=r.getheader('Location');
                if not target: raise ValueError('Redirection illisible.')
                current=public_url(urljoin(current,target));continue
            if r.status==202:raise ValueError('Page non disponible ou vérification demandée.')
            if r.status!=200:raise ValueError('Page indisponible (HTTP %d).'%r.status)
            typ=r.headers.get_content_type().lower()
            if not (typ.startswith('text/') or typ in ('application/json','application/xml','application/xhtml+xml','application/rss+xml','application/atom+xml') or typ.endswith('+json') or typ.endswith('+xml')):raise ValueError('La page n’est pas un document texte.')
            if (r.getheader('Content-Encoding') or 'identity').lower()!='identity':raise ValueError('Encodage de transfert non pris en charge.')
            body=bytearray()
            while len(body)<=limit:
                if time.monotonic()>deadline:raise ValueError('Délai de lecture dépassé.')
                chunk=r.read1(min(32768,limit+1-len(body)))
                if not chunk:break
                body.extend(chunk)
            truncated=len(body)>limit
            if truncated and not allow_partial:raise ValueError('Réponse trop volumineuse.')
            return current,bytes(body[:limit]),typ,r.headers.get_content_charset() or 'utf-8',truncated
        finally: conn.close()
    raise ValueError('Trop de redirections HTTPS.')


class _VisibleText(HTMLParser):
    def __init__(self):super().__init__(); self.parts=[];self.title=[];self.hidden=0;self.in_title=False
    def handle_starttag(self,tag,attrs):
        if tag in ('script','style','noscript','template','svg'):self.hidden+=1
        elif tag=='title':self.in_title=True
        elif not self.hidden and tag in ('p','br','article','h1','h2','h3','li','tr','div','pre'):self.parts.append('\n')
    def handle_endtag(self,tag):
        if tag in ('script','style','noscript','template','svg'):self.hidden=max(0,self.hidden-1)
        elif tag=='title':self.in_title=False
    def handle_data(self,value):
        if self.hidden:return
        if self.in_title:self.title.append(value)
        else:self.parts.append(value)


def read_page(url):
    final,raw,typ,charset,cut=_document(url,allow_partial=True)
    try: content=raw.decode(charset,errors='replace')
    except LookupError:content=raw.decode('utf-8',errors='replace')
    title=''
    if typ in ('text/html','application/xhtml+xml'):
        parser=_VisibleText();parser.feed(content);parser.close();title=' '.join(''.join(parser.title).split())[:240]
        content='\n'.join(s for row in ''.join(parser.parts).splitlines() if (s:=' '.join(row.split())))
    if not content.strip():raise ValueError('Aucun texte lisible dans cette page.')
    return {'success':True,'url':final,'title':title,'content':content[:TEXT_LIMIT],'truncated':cut or len(content)>TEXT_LIMIT}


def search_pages(query,maximum=5):
    from src.core.tools.web_search import WebSearchInput,web_search
    if not isinstance(query,str) or not 1<=len(query.strip())<=300 or _SECRETS.search(query):raise ValueError('Requête vide, trop longue ou sensible.')
    if type(maximum) is not int or not 1<=maximum<=10:raise ValueError('Demandez entre 1 et 10 résultats.')
    res=web_search(WebSearchInput(query.strip(),maximum));valid=[]
    for item in res.results:
        try:url=public_url(item.get('url',''))
        except (ValueError,UnicodeError):continue
        valid.append({'title':str(item.get('title',''))[:240],'url':url,'snippet':str(item.get('snippet',''))[:720],'source':str(item.get('source') or 'DuckDuckGo')[:32]})
    if not valid:return {'success':False,'results':[],'error':res.error or 'Aucun résultat HTTPS exploitable.'}
    return {'success':True,'results':valid,'sources':list(dict.fromkeys(x['source'] for x in valid))}
