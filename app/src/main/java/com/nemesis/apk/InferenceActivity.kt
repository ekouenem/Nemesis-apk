package com.nemesis.apk

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import com.chaquo.python.Python
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Independent native pages. Opening a provider never selects it or submits a message. */
class InferenceActivity : Activity() {
    private val ink=StudioDesign.ink;private val muted=StudioDesign.muted;private val blue=StudioDesign.clay;private val pale=StudioDesign.tint
    private val line=StudioDesign.edge;private val canvas=StudioDesign.paper;private val white=StudioDesign.surface
    private val worker=Executors.newSingleThreadExecutor()
    private var detail=false;private var loading=false;private var notice="";private var failure=false
    private lateinit var body:LinearLayout
    override fun onCreate(state:Bundle?){super.onCreate(state);detail=state?.getBoolean("detail")?:false;window.statusBarColor=white;window.navigationBarColor=white;window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;render()}
    override fun onSaveInstanceState(out:Bundle){super.onSaveInstanceState(out);out.putBoolean("detail",detail)}
    override fun onDestroy(){worker.shutdownNow();super.onDestroy()}
    @Deprecated("Deprecated in Java") override fun onBackPressed(){if(detail){detail=false;notice="";render()}else finish()}
    private fun dp(v:Int)=(v*resources.displayMetrics.density+.5f).toInt()
    private fun bg(c:Int,r:Int=16,outline:Int?=null)=GradientDrawable().apply{setColor(c);cornerRadius=dp(r).toFloat();outline?.let{setStroke(dp(1),it)}}
    private fun col()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun txt(s:String,size:Float,color:Int=ink,bold:Boolean=false)=TextView(this).apply{text=s;textSize=size;setTextColor(color);if(size>=21f)typeface=StudioDesign.display else if(bold)typeface=StudioDesign.medium;includeFontPadding=true}
    private fun gap(c:LinearLayout,v:Int){c.addView(View(this),LinearLayout.LayoutParams(1,dp(v)))}
    private fun button(s:String,solid:Boolean=false,enabled:Boolean=true,fn:()->Unit)=Button(this).apply{text=s;isAllCaps=false;textSize=14f;minHeight=dp(48);minimumHeight=dp(48);setPadding(dp(12),dp(7),dp(12),dp(7));background=bg(if(solid)blue else pale,12);setTextColor(if(solid)white else blue);isEnabled=enabled;alpha=if(enabled)1f else .48f;setOnClickListener{fn()}}
    private fun group(name:String):LinearLayout{gap(body,18);body.addView(txt(name,11f,muted,true));gap(body,6);return col().apply{background=bg(white,17,line);setPadding(dp(15),dp(14),dp(15),dp(14));body.addView(this,LinearLayout.LayoutParams(-1,-2))}}
    private fun desc(c:LinearLayout,s:String){gap(c,4);c.addView(txt(s,13f,muted))}
    private fun note(s:String,bad:Boolean=false){notice=s;failure=bad;render()}
    private fun toast(s:String){Toast.makeText(this,s,Toast.LENGTH_LONG).show()}
    private fun openDetail(){detail=true;notice="";render()}
    private fun publicTest()=(applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0 && java.io.File(filesDir,".harbor-public-preview").isFile
    private fun busy()=JobRunner.busySession!=null
    private fun toggle(id:String){
        if(busy()){toast("Attendez la fin de l’envoi en cours.");return}
        val current=InferenceStore.engine(this)
        if(current==id){InferenceStore.select(this,InferenceStore.OFF);note("Moteur désactivé. Aucun envoi tant qu’un moteur n’est pas choisi.");return}
        if(id==InferenceStore.TH){
            if(!InferenceStore.hasKey(this)||InferenceStore.model(this)==null){detail=true;note("Enregistrez votre clé puis choisissez un modèle avant l’activation.");return}
            AlertDialog.Builder(this).setTitle("Utiliser TokenHarbor ?").setMessage("TokenHarbor recevra les messages de ce fil, les médias autorisés, les consignes du projet et les résultats des outils appelés pendant ce tour. Une tâche peut nécessiter plusieurs appels. Vos conversations ne sont pas envoyées lors de l’activation. Les appels peuvent consommer vos crédits.").setNegativeButton("Annuler",null).setPositiveButton("Activer"){_,_->if(!busy() && InferenceStore.select(this,id)) note("TokenHarbor est actif pour les prochains envois.") else toast("Activation impossible.")}.show()
        }else{InferenceStore.select(this,id);note("NemApi est actif pour les prochains envois.")}
    }
    private fun render(){
        val outer=col().apply{setBackgroundColor(canvas)};val header=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setBackgroundColor(white);setPadding(dp(10),dp(6),dp(14),dp(6))}
        header.addView(button("‹"){onBackPressed()}.apply{contentDescription="Retour"},LinearLayout.LayoutParams(dp(48),dp(46)));val head=col().apply{setPadding(dp(12),0,0,0);addView(txt(if(detail)"TokenHarbor" else "Moteur d’inférence",20f,ink,true));addView(txt(if(detail)"API personnelle · tokenharbor.ai" else "Paramètres de NEMESIS",12f,muted))};header.addView(head);outer.addView(header)
        val scroll=ScrollView(this).apply{isFillViewport=true};body=col().apply{setPadding(dp(18),dp(16),dp(18),dp(26))};scroll.addView(body);outer.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));setContentView(outer)
        if(notice.isNotEmpty()){body.addView(txt(notice,14f,if(failure)Color.rgb(153,56,30) else blue,true).apply{setPadding(dp(12),dp(10),dp(12),dp(10));background=bg(if(failure)Color.rgb(255,241,231)else pale,12)});gap(body,12)}
        if(detail) detailPage() else listPage()
    }
    private fun listPage(){
        body.addView(txt("Choisir un moteur",24f,ink,true));desc(body,"Un seul moteur à la fois. Ouvrez une carte pour la configurer ; le bouton change la destination des prochains messages.")
        val current=InferenceStore.engine(this)
        fun card(id:String,name:String,tag:String,copy:String,open:()->Unit){
            val c=group(tag);val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL};val nameView=txt(name,19f,ink,true);row.addView(nameView,LinearLayout.LayoutParams(0,-2,1f));row.addView(txt(if(current==id)"ACTIF" else "INACTIF",10.5f,if(current==id)blue else muted,true).apply{background=bg(if(current==id)pale else canvas,12);setPadding(dp(9),dp(4),dp(9),dp(4))});c.addView(row);desc(c,copy);c.isClickable=true;c.isFocusable=true;c.setOnClickListener{open()};gap(c,12)
            val actions=LinearLayout(this);actions.addView(button("Configurer",false,true,open),LinearLayout.LayoutParams(0,-2,1f));actions.addView(View(this),LinearLayout.LayoutParams(dp(8),1));actions.addView(button(if(current==id)"Désactiver" else "Activer",current!=id,!busy()){toggle(id)},LinearLayout.LayoutParams(0,-2,1f));c.addView(actions)
        }
        card(InferenceStore.NEM,"NemApi","01  /  MOTEUR INTÉGRÉ","Session DeepSeek gérée par NemApi. Actif par défaut à l’installation."){startActivity(Intent(this,com.nemap.android.MainActivity::class.java))}
        card(InferenceStore.TH,"TokenHarbor","02  /  API À LA DEMANDE","Clé personnelle, catalogue de modèles et historique transmis à chaque requête."){openDetail()}
        gap(body,18);body.addView(txt("Aucun basculement automatique en cas de panne ou de manque de crédits.",13f,muted))
    }
    private fun detailPage(){
        val has=InferenceStore.hasKey(this); val m=InferenceStore.model(this);val id=InferenceStore.selected(this);val cfg=InferenceStore.tuning(this);val active=InferenceStore.engine(this)==InferenceStore.TH
        body.addView(txt(if(active)"Moteur actif" else "Configuration du moteur",22f,ink,true));desc(body,"Le catalogue peut être consulté sans activer le moteur. Aucun appel de génération pendant la configuration.")
        if(publicTest())desc(body,"Émulateur public : les visiteurs peuvent utiliser la clé configurée. Modèles :free uniquement ; recherche Web, lecture des pages HTTPS et outils du workspace disponibles. Le lecteur Web reçoit les recherches et URL. En mode Code, le test Python isolé reçoit le fichier .py choisi et les cas de test, sans accès au téléphone ni au réseau. Les comptes privés et le terminal libre ne sont pas partagés.")
        val a=group("ACCÈS API");a.addView(txt(if(has)"Clé enregistrée" else "Aucune clé enregistrée",17f,ink,true));desc(a,"Chiffrée sur cet appareil avec Android Keystore. Ne saisissez pas de clé réelle sur un écran partagé.");gap(a,10);a.addView(button(if(has)"Remplacer la clé" else "Enregistrer une clé",!has,!loading && !busy()){editKey()});if(has){gap(a,5);a.addView(button("Oublier la clé",false,!loading && !busy()){AlertDialog.Builder(this).setTitle("Oublier la clé et le catalogue ?").setMessage("Les discussions seront conservées. Si TokenHarbor est actif, les envois seront désactivés.").setNegativeButton("Annuler",null).setPositiveButton("Oublier"){_,_->InferenceStore.forget(this);note("Clé supprimée de cet appareil.")}.show()})}
        val cat=group("CATALOGUE");val count=InferenceStore.models(this).length();cat.addView(txt(if(id.isBlank())"Aucun modèle sélectionné" else id,17f,ink,true));desc(cat,if(count==0)"Enregistrez une clé et chargez les modèles disponibles pour votre compte." else "$count modèles en cache · liste issue de votre clé.");gap(cat,10)
        cat.addView(button(if(loading)"Chargement…" else "Actualiser le catalogue",false,has && !loading){refresh()});gap(cat,6);cat.addView(button("Choisir un modèle",false,count>0 && !loading && !busy()){pickModel()})
        val options=group("RÉGLAGES DU MODÈLE");options.addView(txt("Contexte et raisonnement",17f,ink,true));desc(options,"Les réglages sont conservés par modèle. L’historique n’est jamais raccourci en silence.");gap(options,10)
        val limit=cfg.optInt("context");val out=cfg.optInt("output");options.addView(button("Fenêtre : ${if(limit>0) "$limit tokens" else "automatique"}",false,m!=null && !busy()){limits()});gap(options,6);options.addView(button("Sortie : ${if(out>0) "$out tokens" else "par défaut"}",false,m!=null && !busy()){limits()});gap(options,6);options.addView(button("Thinking : ${cfg.optString("effort").ifBlank{"automatique"}}",false,m!=null && !busy()){thinking()})
        val media=group("PIÈCES JOINTES");val mods=m?.optJSONArray("modalities");val available=mods?.let{arr->(0 until arr.length()).map{arr.optString(it)}};media.addView(txt("Entrées du modèle",17f,ink,true));desc(media,when{m==null->"Choisissez d’abord un modèle.";available==null->"Modalités non déclarées : activez seulement les formats pris en charge par votre modèle.";else->"Modalités annoncées : ${available.joinToString(", ").ifBlank{"aucune"}}."})
        fun mediaSwitch(key:String,title:String,allowed:Boolean){val tog=Switch(this);tog.text=title;tog.setTextColor(ink);tog.textSize=14f;tog.minHeight=dp(48);tog.isEnabled=m!=null && allowed && !busy();tog.isChecked=cfg.optBoolean(key) && allowed;tog.setOnCheckedChangeListener{_,v->InferenceStore.update(this,id,InferenceStore.tuning(this).put(key,v))};media.addView(tog)}
        mediaSwitch("images","Autoriser les images",available==null || "image" in available);mediaSwitch("media","Autoriser les autres médias",available==null || available.any{it in setOf("audio","file","pdf","document","documents","text")});desc(media,"Images JPEG, PNG, GIF, WebP ; audio WAV/MP3, PDF et texte UTF-8 selon le modèle. 8 Mio de pièces au total par requête. Pas de vidéo dans cette version.")
        gap(body,18);body.addView(button(if(active)"Désactiver TokenHarbor" else "Activer TokenHarbor",true,!busy()){toggle(InferenceStore.TH)});gap(body,10);body.addView(txt("Seuls les messages de cette discussion sont repris. Les résultats utiles des outils sont transmis pendant le tour en cours. Ni les anciens journaux ni les cookies et URL NemApi ne sont repris.",12f,muted))
    }
    private fun editKey(){
        val field=EditText(this).apply{hint="Clé API personnelle";setSingleLine(true);inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS;isSaveEnabled=false;imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING}
        val box=col().apply{setPadding(dp(22),dp(8),dp(22),0);addView(field)};val dlg=AlertDialog.Builder(this).setTitle("Clé TokenHarbor").setMessage("Utilisez une clé de votre compte TokenHarbor. Une nouvelle clé réinitialise la sélection du modèle.").setView(box).setNegativeButton("Annuler",null).setPositiveButton("Enregistrer",null).create()
        dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE);dlg.show();dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE);dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            try{InferenceStore.saveKey(this,field.text.toString());field.text.clear();dlg.dismiss();notice="Clé enregistrée. Chargement du catalogue…";refresh()}catch(e:IllegalArgumentException){field.error="Clé invalide ou incomplète."}catch(e:Exception){field.error="Impossible de chiffrer la clé sur cet appareil."}
        }
    }
    private fun refresh(){if(loading || !InferenceStore.hasKey(this))return;loading=true;failure=false;notice="Lecture du catalogue TokenHarbor…";render();val c=applicationContext;val rev=InferenceStore.revision(c)
        worker.execute{val answer=try{JSONObject(Python.getInstance().getModule("providers.tokenharbor").callAttr("catalog_json",InferenceStore.readKey(c,rev)).toString())}catch(e:Exception){JSONObject().put("ok",false).put("error","Impossible de lire le catalogue. Vérifiez le réseau et la clé.")}
            runOnUiThread{if(!isDestroyed&&!isFinishing){loading=false;if(rev!=InferenceStore.revision(c)){note("La clé a changé. Actualisez le catalogue.");return@runOnUiThread};val a=answer.optJSONArray("models");if(answer.optBoolean("ok") && a!=null && InferenceStore.cache(c,rev,a)){note(if(a.length()==0)"Aucun modèle disponible pour cette clé." else "Catalogue actualisé : ${a.length()} modèles.")}else note(answer.optString("error","Catalogue indisponible."),true)}}
        }
    }
    private fun pickModel(){val arr=InferenceStore.models(this);val ids=(0 until arr.length()).map{arr.getJSONObject(it).getString("id")}.filter{!publicTest()||it.endsWith(":free")};val box=col().apply{setPadding(dp(16),dp(8),dp(16),0)};val filter=EditText(this).apply{hint="Rechercher un modèle";setSingleLine(true)};box.addView(filter);val list=ListView(this);box.addView(list,LinearLayout.LayoutParams(-1,dp(300)));var shown=ids
        fun update(q:String){shown=ids.filter{it.contains(q,ignoreCase=true)};list.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,shown)}
        update("");val dlg=AlertDialog.Builder(this).setTitle("Modèle TokenHarbor").setView(box).setNegativeButton("Fermer",null).create();filter.addTextChangedListener(object:TextWatcher{override fun beforeTextChanged(s:CharSequence?,a:Int,c:Int,f:Int){};override fun afterTextChanged(s:Editable?){};override fun onTextChanged(s:CharSequence?,i:Int,b:Int,c:Int){update(s.toString())}});list.setOnItemClickListener{_,_,pos,_->InferenceStore.choose(this,shown[pos]);dlg.dismiss();note("Modèle sélectionné : ${shown[pos]}.")};dlg.show()
    }
    private fun limits(){val m=InferenceStore.model(this)?:return;val id=m.getString("id");val cfg=InferenceStore.tuning(this);val cap=m.optInt("context");val c=col().apply{setPadding(dp(22),dp(8),dp(22),0)}
        fun number(title:String,k:String):EditText{c.addView(txt(title,14f,ink,true));return EditText(this).apply{inputType=InputType.TYPE_CLASS_NUMBER;hint="Automatique";setSingleLine(true);cfg.optInt(k).takeIf{it>0}?.let{setText(it.toString())};c.addView(this)}}
        val ctx=number("Fenêtre totale (tokens)","context");val out=number("Réponse maximale (tokens)","output");val dlg=AlertDialog.Builder(this).setTitle("Budget de contexte").setMessage((if(cap>0)"Fenêtre annoncée : $cap tokens. " else "Fenêtre non déclarée par le catalogue. ")+"Laissez vide pour le réglage du modèle. Le contrôle local estime le texte ; le fournisseur compte les médias.").setView(c).setNegativeButton("Annuler",null).setPositiveButton("Enregistrer",null).create();dlg.show();dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            fun get(e:EditText)=if(e.text.isBlank())0 else e.text.toString().toIntOrNull()?:-1
            val x=get(ctx);val y=get(out);if(x<0 || (cap>0 && x>cap)){ctx.error="Valeur invalide ou supérieure au modèle.";return@setOnClickListener};val max=if(x>0)x else cap;if(y<0 || (max>0 && y>=max)){out.error="Laissez de la place pour l’historique.";return@setOnClickListener};InferenceStore.update(this,id,cfg.put("context",x).put("output",y));dlg.dismiss();note("Budget enregistré.")}
    }
    private fun thinking(){val m=InferenceStore.model(this)?:return;val id=m.getString("id");val cfg=InferenceStore.tuning(this);val known=m.optJSONArray("efforts");val values=mutableListOf("");if(m.optBoolean("can_disable"))values.add("none");values.addAll(if(known==null) listOf("minimal","low","medium","high","xhigh") else (0 until known.length()).map{known.optString(it)})
        val names=values.map{when(it){""->"Automatique (ne rien imposer)";"none"->"Désactivé";else->it+(if(known==null)" · non vérifié" else "")}}.toTypedArray();AlertDialog.Builder(this).setTitle("Niveau de raisonnement").setSingleChoiceItems(names,values.indexOf(cfg.optString("effort"))){d,i->InferenceStore.update(this,id,cfg.put("effort",values[i]));d.dismiss();note("Niveau de raisonnement enregistré.")}.setNegativeButton("Annuler",null).show()
    }
}
