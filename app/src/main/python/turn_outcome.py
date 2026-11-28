"""Validate unambiguous deliverables. Never replay a user request, an action, or an uncertain submission."""
import re
import unicodedata

def fold(s):return ''.join(c for c in unicodedata.normalize('NFKD',str(s).casefold().replace('’',"'")) if not unicodedata.combining(c))
_CREATE=r'\b(?:cre(?:e|er|ez|r)(?:s)?|gener(?:e|er|ez)|redig(?:e|er|ez)|produi(?:s|re|sez)|fai(?:s|tes)|faire|fournis|prepare[rz]?|exporte[rz]?|convertis|convertir|transforme[rz]?|mets?|obtenir|envoie|donne|create|generate|make|produce|prepare|export|convert|deliver|send|build|write)\b'
_PROMISE=r"\b(?:je (?:vais|m'en (?:occupe|charge)|commence|m'y mets|prepare|lance|verifie|cree)|je te (?:prepare|fais)|je vous (?:prepare|fais)|let me|i(?:'ll| will| am going to|'m going to)|i'm (?:starting|preparing|working)|un instant|one moment)\b"
_ACK=r"^(?:d'accord|entendu|bien sur|compris|ok(?:ay)?|certainement|on y va|sure|absolutely|understood|got it|c'est parti)[ .!,:;…]*$"
_BLOCK=r"\b(?:je ne (?:peux|dispose|suis pas en mesure)|je n'ai pas|il (?:me )?manque|j'ai besoin|impossible|indisponible|pas acces|ne permet pas|interdit|i (?:can.?t|cannot|need|don.t have)|unable|not allowed|unavailable|i won.t)\b"
class Outcome:
    def __init__(self,mode,text,tools):
        self.active=mode in ('work','code');s=fold(text);self.goal=None;self.actions=0;self.attempts=set();self.proven=set();self.corrected=False;self.other_write=False;self.baseline=None
        # Only a requested OUTPUT, never a PDF being read or used as the input to a conversion.
        # A user can still ask how to do something, refuse an action, or require clarification.
        question_about=re.search(r"^(?:.{0,18}\b)?(?:comment (?:creer|faire|generer)|how (?:to|do i|can i)|explique(?:-moi)? comment|explain how|sais.tu (?:creer|generer))\b",s)
        neg=bool(re.search(r"\b(?:ne (?:me )?(?:cree|genere|fais|prepare|produis) pas|ne pas (?:creer|generer)|do not (?:create|make)|don't (?:create|make)|sans (?:creer|generer))\b",s))
        verbs=list(re.finditer(_CREATE,s));outputs={'create_pdf':r'\bpdf\b','create_document':r'\b(?:docx|document word)\b','create_spreadsheet':r'\b(?:xlsx|classeur excel)\b'}
        self.may_act=self.active and not neg and not question_about
        if self.may_act:
            targets=[]
            for n,pat in outputs.items():
                if n not in tools:continue
                for hit in re.finditer(pat,s):
                    lead=s[:hit.start()];v=next((v for v in reversed(verbs) if v.end()<=hit.start()),None);segment=lead[v.end():] if v else ''
                    formatted=re.search(r"(?:en|au format|as (?:an? )?|to (?:an? )?|into (?:an? )?|format)\s*(?:fichier |format )?\.?$",lead)
                    direct=v and len(segment)<92 and not re.search(r"\b(?:de ce|du|depuis|from|this|existing|attached|fourni|joint|source|pour lire|sur ce|dans ce|extract|resume de|a partir|about|about a|concernant)\b",segment)
                    wish=re.search(r"(?:je (?:veux|souhaite|voudrais)|i (?:need|want)|donne.moi|il me faut) (?:un |a |une )?(?:fichier |document )?$",lead)
                    if (formatted and (verbs or wish)) or direct or wish:targets.append((2 if formatted else 1,hit.start(),n))
            if targets:self.goal=max(targets)[2]
        # Correct the specific false claim that an offered shell is limited to a command list.
        # No command is inferred from untrusted text and no automatic shell action is issued.
        self.install_check=bool(self.active and 'bash' in tools and re.search(r'\b(?:installe[es]?|installed|dans (?:ton|le) path|in (?:your|the) path)\b',s) and not re.search(r"\b(?:comment|pourquoi|explique|how|why|explain|sans executer|ne lance|n'execute|do not run|don't run)\b",s))
        self.action_request=self.active and not question_about and not neg and bool(re.search(r'\b(?:recherche[rz]?|verifi\w*|inspect\w*|execut\w*|test(?:e|er|ez)?|lance[rz]?|search|check|run|write|edite|modifie|create|creer|cree|fais)\b',s))
    def observe(self,name,result):
        self.actions+=1;self.attempts.add(name)
        if name in ('create_pdf','create_document','create_spreadsheet') and result.get('success') is True and result.get('path') and isinstance(result.get('bytes'),int) and result['bytes']>0 and (name!='create_pdf' or result.get('verified') is True):self.proven.add(name)
    def decide(self,answer):
        """('final'|'continue'|'blocked', explanation). Continuation only after a fully received stop."""
        a=fold(answer).strip();promise=bool(re.search(_PROMISE,a) or re.fullmatch(_ACK,a));blocked=bool(re.search(_BLOCK,a));question=bool(re.search(r'\?\s*$',a)) and not re.search(r'(?:voici|telecharg|ci.joint|attached|download|fichier (?:cree|disponible)|pdf (?:est )?(?:pret|cree)|here is|created|\.pdf|\.docx|\.xlsx)',a)
        # A promise to act is not the action. The requested OUTPUT format comes only from
        # the user's message, never from a format mentioned as input or from the model's plan.
        pledged=promise and len(a)<420 and bool(re.search(r"\b(?:creer|generer|produire|exporter|enregistrer|chercher|consulter|tester|executer|verifier|inspecter|create|generate|run|search|check|test|inspect|save)\b",a))
        if self.install_check and not self.actions and not question and re.search(r'\b(?:shell|bash|commandes?|commands?)\b',a) and re.search(r'\b(?:limite[es]?|limited|restreint[es]?|restricted|predefini[es]?|autorisees|allowlist|whitelist|liste blanche|diagnostics only)\b',a):
            if self.corrected:return 'blocked','Aucune vérification dans le shell n’a été effectuée ; le programme n’est ni confirmé présent ni confirmé absent.'
            self.corrected=True;return 'continue','Le registre de ce tour fournit un vrai Bash, sans liste de commandes. Mesure la présence du programme demandé avec command -v avant de conclure, ou explique un obstacle effectivement observé. Ne réexécute aucune action.'
        if not self.active or blocked or question:return 'final',''
        missing=self.goal and self.goal not in self.proven
        if not missing and not (self.may_act and not self.actions and ((self.action_request and promise and len(a)<420) or pledged)):return 'final',''
        if self.corrected or self.goal in self.attempts or (missing and self.other_write):
            return 'blocked',('Aucune création de fichier confirmée pour cette demande.' if missing else 'La tâche annoncée n’a pas été exécutée.')+' Aucun appel précédent n’a été rejoué.'
        self.corrected=True
        instruction=('Le livrable demandé n’est pas confirmé. Utilise '+self.goal+' avec le contenu demandé' if missing else 'La réponse annonce une action qui n’a pas été exécutée. Utilise l’outil adapté')
        return 'continue',instruction+' dans ce tour, ou explique le blocage réel ou la précision indispensable. Ne répète aucune action déjà exécutée.'
    @staticmethod
    def announcement(answer):return len(answer)<=420 and bool(re.search(_PROMISE,fold(answer)) or re.fullmatch(_ACK,fold(answer).strip()))
