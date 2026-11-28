"""Office and source operations on bounded input. No host command interpreter or external packages."""
import ast
import csv
import difflib
import io
import math
import re
import sqlite3
import time
import zipfile
from decimal import Decimal
from xml.sax.saxutils import escape


def utf8(path,limit=262144):
    with path.open('rb') as f: data=f.read(limit+1)
    if len(data)>limit:raise ValueError('Fichier trop volumineux pour cette opération ciblée.')
    if b'\0' in data:raise ValueError('Fichier texte UTF-8 requis.')
    return data.decode('utf-8-sig')


def csv_summary(path,delimiter=','):
    if delimiter not in (',',';','\t'):raise ValueError('Séparateur CSV invalide.')
    rows=csv.reader(io.StringIO(utf8(path,1024*1024),newline=''),delimiter=delimiter,strict=True)
    header=next(rows,None)
    if not header or len(header)>100:raise ValueError('En-tête CSV absent ou supérieur à 100 colonnes.')
    stats=[{'name':s,'empty':0,'numeric':0} for s in header];sums=[Decimal(0) for _ in header];count=0
    for i,row in enumerate(rows,2):
        if not row:continue
        if len(row)!=len(stats):raise ValueError('Nombre de colonnes incohérent à la ligne %d.'%i)
        count+=1
        for k,v in enumerate(row):
            if not v.strip():stats[k]['empty']+=1;continue
            if not re.fullmatch(r'[+-]?\d{1,18}(?:\.\d{1,8})?',v.strip()):continue
            sums[k]+=Decimal(v.strip());stats[k]['numeric']+=1
    for k,s in enumerate(stats):
        if s['numeric'] and s['numeric']+s['empty']==count:s['sum']=str(sums[k])
    return {'success':True,'data_rows':count,'columns':stats}


def _xml(value):
    s=str(value)
    if len(s)>32767 or any(not (x in (9,10,13) or 32<=x<=0xd7ff or 0xe000<=x<=0xfffd or 0x10000<=x<=0x10ffff) for x in map(ord,s)):raise ValueError('Texte de cellule ou de paragraphe invalide.')
    return escape(s)


def office_bytes(kind,args):
    # A small, interoperable OOXML subset. No macros, formulas, external relationships or computed links.
    rel='http://schemas.openxmlformats.org/package/2006/relationships';office='http://schemas.openxmlformats.org/officeDocument/2006/relationships'
    def rels(items):return '<Relationships xmlns="%s">'%rel+''.join('<Relationship Id="rId%d" Type="%s/%s" Target="%s"/>'%(i+1,office,t,x) for i,(t,x) in enumerate(items))+'</Relationships>'
    typ='application/vnd.openxmlformats-officedocument.'; entries={}
    if kind=='create_document':
        ttl=args['title'];paras=args['paragraphs']
        if not isinstance(ttl,str) or not isinstance(paras,list) or not 1<=len(paras)<=300 or any(not isinstance(v,str) for v in paras):raise ValueError('Titre et liste de paragraphes texte requis.')
        target='word/document.xml';over={target:typ+'wordprocessingml.document.main+xml'}
        def par(s,heading=False):return '<w:p><w:pPr><w:spacing w:after="160"/></w:pPr><w:r>'+('<w:rPr><w:b/><w:color w:val="263645"/><w:sz w:val="36"/></w:rPr>' if heading else '')+'<w:t xml:space="preserve">'+_xml(s)+'</w:t></w:r></w:p>'
        entries[target]='<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>'+par(ttl,True)+''.join(par(line) for v in paras for line in v.split('\n'))+'<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:bottom="1134" w:left="1134" w:right="1134"/></w:sectPr></w:body></w:document>'
    else:
        rows=args['rows'];target='xl/workbook.xml';sheet='xl/worksheets/sheet1.xml';ns='http://schemas.openxmlformats.org/spreadsheetml/2006/main';over={target:typ+'spreadsheetml.sheet.main+xml',sheet:typ+'spreadsheetml.worksheet+xml'}
        if not isinstance(rows,list) or not 1<=len(rows)<=1000:raise ValueError('Fournissez de 1 à 1 000 lignes.')
        def col(j):return (chr(64+(j-1)//26) if j>26 else '')+chr(65+(j-1)%26)
        def cell(v,ref):
            if type(v) in (float,int) and math.isfinite(v):return '<c r="%s"><v>%s</v></c>'%(ref,v)
            if v is None:return ''
            if type(v) is bool:return '<c r="%s" t="b"><v>%d</v></c>'%(ref,v)
            if not isinstance(v,str):raise ValueError('Valeur de cellule invalide.')
            return '<c r="%s" t="inlineStr"><is><t xml:space="preserve">%s</t></is></c>'%(ref,_xml(v))
        lines=[]
        for i,row in enumerate(rows,1):
            if not isinstance(row,list) or not 1<=len(row)<=52:raise ValueError('De 1 à 52 colonnes par ligne.')
            lines.append('<row r="%d">'%i+''.join(cell(v,col(j)+str(i)) for j,v in enumerate(row,1))+'</row>')
        entries[target]='<workbook xmlns="%s" xmlns:r="%s"><sheets><sheet name="Données" sheetId="1" r:id="rId1"/></sheets></workbook>'%(ns,office)
        entries['xl/_rels/workbook.xml.rels']=rels([('worksheet','worksheets/sheet1.xml')]);entries[sheet]='<worksheet xmlns="%s"><sheetData>'%ns+''.join(lines)+'</sheetData></worksheet>'
    entries['_rels/.rels']=rels([('officeDocument',target)])
    entries['[Content_Types].xml']='<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>'+''.join('<Override PartName="/%s" ContentType="%s"/>'%(n,t) for n,t in over.items())+'</Types>'
    if sum(map(len,entries.values()))>2000000:raise ValueError('Document trop volumineux.')
    buf=io.BytesIO()
    with zipfile.ZipFile(buf,'w',zipfile.ZIP_DEFLATED) as z:
        for n,xml in entries.items():z.writestr(n,'<?xml version="1.0" encoding="UTF-8"?>'+xml)
    return buf.getvalue()


def outline(path):
    tree=ast.parse(utf8(path)); stack=[('',tree)]; symbols=[]
    while stack and len(symbols)<300:
        parent,node=stack.pop(); nested=[]
        for child in getattr(node,'body',[]):
            if not isinstance(child,(ast.ClassDef,ast.FunctionDef,ast.AsyncFunctionDef)):continue
            name=parent+child.name;symbols.append({'name':name,'kind':'class' if isinstance(child,ast.ClassDef) else 'function','line':child.lineno,'end_line':getattr(child,'end_lineno',None)});nested.append((name+'.',child))
        stack.extend(reversed(nested))
    return {'success':True,'symbols':sorted(symbols,key=lambda x:x['line'])[:300],'truncated':len(symbols)>300 or bool(stack)}


def diff(left,right,a,b):
    l,r=utf8(left,65536),utf8(right,65536);d=''.join(difflib.unified_diff(l.splitlines(True),r.splitlines(True),fromfile=a,tofile=b));return {'success':True,'equal':l==r,'diff':d[:16000],'truncated':len(d)>16000}


def sql_test(path,cases):
    """Execute a workspace SELECT on JSON parameters in isolated memory, compare typed rows.
    No file handles, extensions, DB attachment or database writes. Never the app SQLite connection.
    """
    sql=utf8(path,16000)
    if not isinstance(cases,list) or not 1<=len(cases)<=30:raise ValueError('Liste de 1 à 30 cas requise.')
    safe_functions=set('abs avg coalesce count date datetime glob ifnull instr julianday length like lower ltrim max min nullif printf replace round rtrim strftime substr sum total trim typeof upper'.split())-{'printf'}
    def authorize(op,a,b,db,src):
        if op in (sqlite3.SQLITE_SELECT,sqlite3.SQLITE_READ,sqlite3.SQLITE_RECURSIVE) or (op==sqlite3.SQLITE_FUNCTION and str(b).lower() in safe_functions):return sqlite3.SQLITE_OK
        return sqlite3.SQLITE_DENY
    deadline=time.monotonic()+1.5; results=[]
    from contextlib import closing
    with closing(sqlite3.connect(':memory:')) as conn:
        if not hasattr(conn,'setlimit'):raise ValueError('SQLite embarqué sans limites de ressources.')
        for cat,v in [(sqlite3.SQLITE_LIMIT_LENGTH,32768),(sqlite3.SQLITE_LIMIT_SQL_LENGTH,16000),(sqlite3.SQLITE_LIMIT_COLUMN,64),(sqlite3.SQLITE_LIMIT_EXPR_DEPTH,60),(sqlite3.SQLITE_LIMIT_VARIABLE_NUMBER,64),(sqlite3.SQLITE_LIMIT_COMPOUND_SELECT,12),(sqlite3.SQLITE_LIMIT_VDBE_OP,12000),(sqlite3.SQLITE_LIMIT_ATTACHED,0)]:conn.setlimit(cat,v)
        conn.execute('PRAGMA temp_store=MEMORY');conn.execute('PRAGMA query_only=ON');conn.set_authorizer(authorize)
        # Instruction budget also bounds work on very fast devices.
        remaining=1000
        def stop():
            nonlocal remaining
            remaining-=1;return int(remaining<0 or time.monotonic()>deadline)
        conn.set_progress_handler(stop,100)
        for i,c in enumerate(cases,1):
            if not isinstance(c,dict) or set(c)!={'params','expected'} or not isinstance(c['params'],list) or not isinstance(c['expected'],list):raise ValueError('Chaque cas contient params et expected (lignes attendues).')
            cur=conn.execute(sql,c['params']);got=[];total=0
            if cur.description is None:raise ValueError('Le fichier doit contenir une requête de lecture unique.')
            for row in cur:
                if len(got)>=100 or any(isinstance(v,bytes) for v in row):raise ValueError('Résultat binaire ou supérieur à 100 lignes.')
                total+=sum(len(str(v)) for v in row)
                if total>32768:raise ValueError('Résultat trop volumineux.')
                got.append(list(row))
            ok=got==c['expected'];result={'case':i,'passed':ok}
            if not ok:result['observed']=str(got[:4])[:500]
            results.append(result)
    passed=sum(r['passed'] for r in results);return {'success':passed==len(results),'runner':'SQLite en mémoire','passed':passed,'total':len(results),'cases':results}
