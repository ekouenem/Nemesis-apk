"""Read-only presentation of real message rows. The provider history remains untouched.
A user message is the turn boundary, not a tool batch or a page of Android history.
"""
import json
import re
from collections import Counter
from agent_capabilities import SPECS
from turn_outcome import Outcome

FILES={'write_file','append','edit','download_file','create_document','create_spreadsheet','create_pdf'}
_PRIVATE={'api_key','apikey','authorization','password','access_token','refresh_token','cookie','set-cookie','secret','reasoning_content','reasoning','thinking','chain_of_thought'}

def scrub(s):
    s=re.sub(r'\b(?:thk_live_|gh[pousr]_|github_pat_|sk-live-)[\w-]{8,}','[masqué]',str(s),flags=re.I)
    return re.sub(r'(?i)(\bBearer\s+)[\w./+=-]{8,}',r'\1[masqué]',s)

def clean(o):
    if isinstance(o,dict):return {k:clean(v) for k,v in o.items() if k.lower() not in _PRIVATE}
    if isinstance(o,list):return [clean(v) for v in o]
    return scrub(o) if isinstance(o,str) else o

def brief(name,args,result):
    args=args if isinstance(args,dict) else {};r=result if isinstance(result,dict) else {}
    path=r.get('path') if name in FILES and r.get('success') is True else None
    if not isinstance(path,str) or not path or path.startswith('/') or '..' in path.split('/') or any(ord(c)<32 for c in path):path=None
    target=next((str(v) for k in ('command','query','url','filename','path','pattern','action','runner','name') if isinstance(v:=args.get(k),str) and v),'')
    return {'tool':str(name)[:100],'state':'pending' if r.get('pending') else 'ok' if r.get('success') is True else 'failed','target':scrub(target)[:160],'file':path or ''}

def _decode(value):
    try:
        v=json.loads(value);return v if 'state' in v and 'tool' in v else brief(v['name'],v.get('parameters'),v.get('result'))
    except (KeyError,TypeError,ValueError):return {'tool':'outil','state':'unknown','target':'','file':''}

def _span(db,sid,turn):
    if turn<0 or (turn and not db.execute("SELECT 1 FROM messages WHERE session_id=? AND id=? AND role='user'",(sid,turn)).fetchone()):raise ValueError('Tour introuvable')
    upper=db.execute("SELECT min(id) FROM messages WHERE session_id=? AND role='user' AND id>?",(sid,turn)).fetchone()[0]
    return (sid,turn,upper or 9223372036854775807)

def _inspect(db,sid,turn):
    rows=db.execute("SELECT id,role,phase,CASE WHEN role='tool' THEN coalesce(nullif(ui_brief,''),text) END AS ev FROM messages WHERE session_id=? AND id>=? AND id<? ORDER BY id",_span(db,sid,turn)).fetchall()
    tools=[r['id'] for r in rows if r['role']=='tool'];first=tools[0] if tools else None;last=tools[-1] if tools else None
    intro=next((r['id'] for r in rows if r['role']=='assistant'),None); kinds={}; steps=[];files={};counts=Counter();failed=0;pending=[]
    for r in rows:
        key=r['id'];role=r['role'];kind=role
        if role=='assistant':
            prog=r['phase']=='progress' or (not r['phase'] and last and key<last and (turn or key>first))
            if prog:kind='intro' if key==intro and (first is None or key<first) else 'note'
            else:kind='partial' if r['phase']=='partial' else 'answer'
        kinds[key]=kind
        if kind=='tool':
            b=_decode(r['ev']);steps.append(dict(b,id=key,kind='tool'));counts[b['tool']]+=1
            if b['state']=='failed':failed+=1
            if b['state']=='pending':pending.append(key)
            if b['file']:files[b['file']]=1
        elif kind=='note':steps.append({'id':key,'kind':'note'})
    # Old turns have no phase labels. Preserve their words, but don't badge a bare,
    # unexecuted document promise as a final deliverable. Nothing is written or resumed.
    if turn and not tools and rows and rows[-1]['role']=='assistant' and not rows[-1]['phase']:
        last_id=rows[-1]['id'];old=db.execute("SELECT substr(text,1,181) FROM messages WHERE id=? AND session_id=?",(last_id,sid)).fetchone()[0]
        if len(old)<=180 and '\n' not in old and Outcome.announcement(old):
            m=db.execute('SELECT mode FROM sessions WHERE id=?',(sid,)).fetchone()[0]
            u=db.execute('SELECT text FROM messages WHERE id=? AND session_id=?',(turn,sid)).fetchone()[0]
            g=Outcome(m,u,{'create_pdf','create_document','create_spreadsheet'})
            if g.goal and g.decide(old)[0]=='continue':kinds[last_id]='unconfirmed'
    lead=next((step['tool'] for step in steps if step['kind']=='tool'),'') if turn and 'intro' not in kinds.values() else ''
    group={'turn':turn,'lead_tool':lead,'intro':intro or 0,'last_tool':last or 0,'last_answer':max((k for k,v in kinds.items() if v=='answer'),default=0),'count':len(tools),'items':len(steps),'first':steps[0]['id'] if steps else 0,'names':dict(counts),'failed':failed,'pending':pending,'files':list(files)}
    return kinds,group,steps

def decorate(db,sid,items):
    groups={};cache={}
    for row in items:
        k=row['id'];turn=k if row['role']=='user' else db.execute("SELECT max(id) FROM messages WHERE session_id=? AND role='user' AND id<=?",(sid,k)).fetchone()[0] or 0
        if turn not in cache:cache[turn]=_inspect(db,sid,turn)[:2]
        kinds,group=cache[turn];row['turn']=turn;row['display']=kinds.get(k,row['role']);groups[str(turn)]=group
    return groups

def page(db,sid,turn,number):
    _,group,steps=_inspect(db,sid,turn);size=12;number=max(0,min(int(number),max(0,(len(steps)-1)//size)));subset=steps[number*size:(number+1)*size]
    for e in subset:
        if e['kind']=='note':
            note,excess=db.execute('SELECT substr(text,1,900),length(text)>900 FROM messages WHERE session_id=? AND id=?',(sid,e['id'])).fetchone();e['note']=scrub(note);e['has_more']=bool(excess)
        else:
            raw=db.execute('SELECT text FROM messages WHERE session_id=? AND id=?',(sid,e['id'])).fetchone()[0]
            try:
                r=clean(json.loads(raw).get('result',{}))
                peek=next((str(r[k]) for k in ('error','output','stdout','local_time','content','path','title','note') if isinstance(r.get(k),str) and r[k]),'')
                if e['tool']=='create_pdf' and r.get('verified') and r.get('success') and isinstance(r.get('pages'),int):
                    n=r['pages'];peek=f"{n} page{'s' if n>1 else ''} · {r.get('bytes',0):,} octets · ouverture vérifiée".replace(',','\u202f')
                if not peek and 'passed' in r:peek=str(r['passed'])+' / '+str(r.get('total','?'))+' tests réussis'
                if not peek and isinstance(r.get('results'),list):peek=str(len(r['results']))+' résultat(s)'
                e['preview']=peek[:220]
            except (ValueError,AttributeError,TypeError):e['preview']=''
    return {'page':number,'size':size,'total':len(steps),'events':subset}

def detail(db,sid,turn,key):
    scope=_span(db,sid,turn);r=db.execute("SELECT role,text FROM messages WHERE session_id=? AND id>=? AND id<? AND id=?",(*scope,key)).fetchone()
    if not r:raise ValueError('Étape introuvable dans ce tour.')
    if r['role']=='assistant' and _inspect(db,sid,turn)[0].get(key)=='note':return {'note':scrub(r['text'])}
    if r['role']!='tool':raise ValueError('Action introuvable dans ce tour.')
    try:
        o=json.loads(r['text']);desc=SPECS.get(o.get('name'),{}).get('description','')
        return {'description':desc,'parameters':clean(o.get('parameters',{})),'result':clean(o.get('result',{}))}
    except (ValueError,TypeError,AttributeError):return {'parameters':{},'result':{'journal':scrub(r['text'])}}
