"""Offline tests: no DNS/connect to actual destinations. Responses, DNS and sockets are synthetic."""
import collections
import contextlib
import email.message
import importlib.util
import io
import json
import socket
import sys
import types
import unittest
from pathlib import Path
from unittest.mock import patch,Mock
import web_documents as w
from src.core.tools import web_search as search


def module_at(name,path):
    spec=importlib.util.spec_from_file_location(name,Path(__file__).resolve().parents[1]/path);m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m);return m


class Page:
    def __init__(self,code=200,body=b'',kind='text/html; charset=utf-8',**headers):
        self.status=code;self.body=io.BytesIO(body);self.headers=email.message.Message();self.headers['Content-Type']=kind
        for k,v in headers.items():self.headers[k.replace('_','-')]=v
    def getheader(self,key):return self.headers.get(key)
    def read1(self,n):return self.body.read(n)


class PublicDocuments(unittest.TestCase):
    @contextlib.contextmanager
    def net(self,pages):
        urls=[];socks=[];tls=Mock();dns=[];responses=iter(pages)
        def resolve(host,port,type):
            dns.append(host);return [(socket.AF_INET,socket.SOCK_STREAM,6,'',('93.184.216.34',443))]
        def new_socket(*args):s=Mock();socks.append(s);return s
        class FakeHTTPS:
            def __init__(self,host,port,timeout,context):self.host=host
            def request(self,method,path,headers):self.connect();urls.append((self.host,method,path,headers));self.r=next(responses)
            def getresponse(self):return self.r
            def close(self):pass
        with patch.object(w.http.client,'HTTPSConnection',FakeHTTPS),patch.object(w.socket,'getaddrinfo',side_effect=resolve),patch.object(w.socket,'socket',side_effect=new_socket),patch.object(w.ssl,'create_default_context',return_value=tls):yield urls,socks,tls,dns
    def test_redirect_revalidates_pins_address_and_verifies_final_hostname(self):
        with self.net([Page(302,Location='https://deux.example.org/page#sommaire'),Page(body=b'<title>Une note</title><p>Premier</p><script>cache</script><p>Deux</p>')]) as (urls,socks,tls,dns):
            res=w.read_page('https://un.example.org/start#ici');self.assertEqual(dns,['un.example.org','deux.example.org']);self.assertEqual([c.kwargs['server_hostname'] for c in tls.wrap_socket.call_args_list],dns);self.assertEqual([s.connect.call_args.args[0] for s in socks],[('93.184.216.34',443)]*2);self.assertEqual([a[2] for a in urls],['/start','/page']);self.assertFalse(any('Authorization' in a[3] or 'Cookie' in a[3] for a in urls));self.assertEqual(res['content'],'Premier\nDeux');self.assertEqual(res['title'],'Une note');self.assertEqual(res['url'],'https://deux.example.org/page')
    def test_mixed_dns_reserved_and_private_addresses_fail_before_connect(self):
        for ip in ('10.1.2.3','127.0.0.1','169.254.1.2','192.0.2.1','::1','fc00::1','ff02::1'):
            addr=[(2,1,6,'',('93.184.216.34',443)),(2,1,6,'',(ip,443))]
            with self.subTest(ip=ip),patch.object(w.socket,'getaddrinfo',return_value=addr),patch.object(w.socket,'socket',side_effect=AssertionError('no socket')):
                with self.assertRaises(ValueError):w.read_page('https://docs.example.org/')
    def test_bad_urls_redirects_and_loops_stop(self):
        for u in ('http://docs.example.org/','https://user:pw@docs.example.org/','https://docs.example.org:8443/','https://127.0.0.1/','https://example.local/','https://preview.app.github.dev/'):
            with self.subTest(u=u),self.assertRaises(ValueError):w.public_url(u)
        with self.net([Page(301,Location='http://docs.example.org/not-https')]) as (urls,*_):
            with self.assertRaises(ValueError):w.read_page('https://docs.example.org/a');
            self.assertEqual(len(urls),1)
        with self.net([Page(301,Location='/a')]),self.assertRaisesRegex(ValueError,'Boucle'):w.read_page('https://docs.example.org/a')
        with self.net([Page(302,Location='/'+str(i)) for i in range(4)]),self.assertRaisesRegex(ValueError,'redirections'):w.read_page('https://docs.example.org/start')
    def test_bytes_text_bounds_content_types_and_failures(self):
        with self.net([Page(body=b'a'*30,kind='text/plain')]):u,b,kind,enc,cut=w._document('https://docs.example.org/',limit=12,allow_partial=True);self.assertTrue(cut);self.assertEqual(len(b),12)
        with self.net([Page(body=b'a'*30)]),self.assertRaisesRegex(ValueError,'volumineuse'):w._document('https://docs.example.org/',limit=12)
        with self.net([Page(body=b'a'*20000,kind='text/plain')]):r=w.read_page('https://docs.example.org/');self.assertTrue(r['truncated']);self.assertEqual(len(r['content']),16000)
        for p in (Page(403),Page(202),Page(body=b'binary',kind='application/octet-stream'),Page(body=b'xxx',Content_Encoding='gzip'),Page(body=b'<style>hidden</style>')):
            with self.net([p]),self.assertRaises(ValueError):w.read_page('https://docs.example.org/')
    def test_result_urls_are_sanitized_with_provenance(self):
        with patch.object(search,'web_search',return_value=search.WebSearchResult(True,[{'title':'Note','url':'https://docs.example.org/p#part','source':'Index','snippet':'Lu'},{'title':'Privé','url':'https://localhost/'}])):
            r=w.search_pages('sujet',3);self.assertEqual(r,{'success':True,'results':[{'title':'Note','url':'https://docs.example.org/p','source':'Index','snippet':'Lu'}],'sources':['Index']})
        with patch.object(search,'web_search',return_value=search.WebSearchResult(False,error='Vérification demandée')):self.assertFalse(w.search_pages('sujet')['success'])
        with self.assertRaises(ValueError):w.search_pages('sujet',True)
    def test_reader_rpc_only_structured_json_and_honest_errors(self):
        server=module_at('preview_reader_test','scripts/preview_web_reader.py');mock=Mock(return_value={'success':True,'content':'test','url':'https://docs.example.org/'})
        def post(path,args,**headers):
            req=object.__new__(server.Handler);data=json.dumps(args).encode();req.rfile=io.BytesIO(data);req.headers=email.message.Message();req.headers['Content-Type']='application/json';req.headers['Content-Length']=str(len(data));req.path=path
            for k,v in headers.items():req.headers[k]=v
            req.reply=Mock();req.calls=collections.deque();req.do_POST();return req.reply.call_args.args
        with patch.object(server.web,'read_page',mock):
            self.assertEqual(post('/v1/read',{'url':'https://docs.example.org/'})[0],200)
            for p,a,heads in [('/else',{},{}),('/v1/read',{},{}),('/v1/read',{'url':'https://docs.example.org/','headers':{}},{}),('/v1/search',{'query':'essai'},{'Origin':'https://client.example'})]:self.assertEqual(post(p,a,**heads)[0],400)
            mock.side_effect=TimeoutError();c,v=post('/v1/read',{'url':'https://docs.example.org/'});self.assertEqual(c,502);self.assertFalse(v['success'])
    def test_debug_client_never_attaches_auth_and_handles_reader_down(self):
        d=module_at('debug_reader_test','app/src/debug/python/harbor_demo_transport.py');conn=Mock();conn.getresponse.return_value.read.return_value=b'{"success":false,"error":"refus"}'
        with patch.object(d,'active',return_value=True),patch.object(w.http.client,'HTTPConnection',return_value=conn) as factory:
            self.assertFalse(d.read_web('web_fetch',{'url':'https://docs.example.org/'})['success']);self.assertEqual(factory.call_args.args,('127.0.0.1',39178));method,path,body,headers=conn.request.call_args.args;self.assertEqual((method,path),('POST','/v1/read'));self.assertEqual(set(headers),{'Connection','Content-Type'});conn.close.assert_called_once();conn.request.side_effect=ConnectionRefusedError();self.assertFalse(d.read_web('web_search',{'query':'essai'})['success'])
