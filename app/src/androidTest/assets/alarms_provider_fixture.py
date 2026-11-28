"""Test APK only. No HTTP fallback, reads no credentials. Two typed outputs exercise the real Android client."""
from datetime import datetime,timedelta,timezone
import json
from providers import tokenharbor as _provider
_original=_provider.complete

def _step(_unused,payload,*_args):
    allmessages=payload['messages'];m=allmessages[-1];role=m['role'];names={tool['function']['name'] for tool in payload.get('tools',[])}
    text=next((r['content'] for r in reversed(allmessages) if r['role']=='user'),'');assert isinstance(text,str) and marker in text,'unexpected session; provider disabled during fixture'
    if role=='tool':
        assert json.loads(m['content'])['success'];return 'Rappel de contrôle enregistré.' if 'automation_schedule' in names else 'Heure de l’appareil confirmée : '+marker
    assert role=='user';due=text.startswith('[Automatisation programmée :');assert due == ('automation_schedule' not in names)
    if due:name='automation_now';args={}
    else:
        name='automation_schedule';args={'title':'Vérification temporaire','prompt':'Lis l’heure locale. '+marker,'run_at':(datetime.now(timezone.utc)+timedelta(seconds=16)).isoformat(timespec='seconds'),'repeat':'none'}
    assert name in names
    return {'role':'assistant','content':None,'tool_calls':[{'id':'check_'+('time' if due else 'schedule'),'type':'function','function':{'name':name,'arguments':json.dumps(args)}}]}
_provider.complete=_step

def release():
    assert _provider.complete is _step
    _provider.complete=_original
