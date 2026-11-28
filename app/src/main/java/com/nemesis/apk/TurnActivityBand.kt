package com.nemesis.apk

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/** One disclosure per user turn. Nothing inside is built or fetched while collapsed. */
internal class TurnActivityBand(context:Context,private val inspect:(View,()->View?)->Unit,
    private val load:(Int,(JSONObject?)->Unit)->Unit,private val detail:(Long,(JSONObject?)->Unit)->Unit):LinearLayout(context){
    private val s=StudioDesign;private fun d(x:Int)=(x*resources.displayMetrics.density+.5f).toInt()
    private fun box(fill:Int,edge:Boolean=false)=GradientDrawable().apply{setColor(fill);cornerRadius=d(11).toFloat();if(edge)setStroke(d(1),s.edge)}
    private fun ripple()=RippleDrawable(ColorStateList.valueOf(0x15676560),box(0),box(-1))
    private fun text(v:String,size:Float,color:Int=s.muted)=TextView(context).apply{text=v;textSize=size;setTextColor(color);includeFontPadding=false;setLineSpacing(d(2).toFloat(),1f)}
    private fun pin(v:View){val key=v.tag;inspect(v){if(v.isAttachedToWindow && v.isShown)v else key?.let{findViewWithTag<View>(it)}}}
    private var closeOpen:(()->Unit)?=null
    private fun a11y(v:View,desc:String,onClick:()->Unit){v.isClickable=true;v.isFocusable=true;v.contentDescription=desc;v.background=ripple();v.setOnClickListener{pin(v);onClick()}}
    // A provider may issue a native call with empty content. This is an interface cue derived
    // from the real first action, not an invented model message, plan, or provider-history entry.
    private val lead=text("",17f,s.ink).apply{typeface=s.display;setPadding(d(2),d(10),d(2),d(5));visibility=GONE}
    private fun opening(name:String):String{
        val verb=when(name){"automation_now"->"vérifier la date et l’heure de l’appareil";"bash"->"lancer une commande";"web_search"->"rechercher des sources sur le Web";"web_fetch"->"consulter la page Web";"create_pdf"->"préparer le document PDF";"create_document"->"préparer le document Word";"create_spreadsheet"->"préparer le classeur";"runtime_info"->"vérifier l’environnement de travail";"list_dir","glob"->"repérer les fichiers du dossier";"grep"->"rechercher dans les fichiers";"read_file","read_lines"->"lire le fichier";"write_file","edit","append"->"travailler sur le fichier";"todo"->"consulter ou organiser les étapes";"check_syntax"->"vérifier la syntaxe";"test_project","run_python_tests","run_sql_tests"->"lancer les tests";else->"appeler l’outil « $name »"}
        return "Première étape : $verb."
    }
    private val top=LinearLayout(context);private val title=text("",13.5f);private val arrow=StudioGlyph(context,"right",s.muted)
    private val indicator=android.widget.ProgressBar(context,null,android.R.attr.progressBarStyleSmall).apply{indeterminateTintList=ColorStateList.valueOf(s.clay);contentDescription="NEMESIS travaille";visibility=GONE}
    private val panel=LinearLayout(context).apply{orientation=VERTICAL;visibility=GONE;setPadding(d(12),0,d(7),d(6))}
    private var expanded=false;private var page=0;private var serial=0;private var current=JSONObject();private var isWorking=false;private var openId=-1L
    private val titles=mapOf("automation_now" to "Lecture de la date locale","bash" to "Commande","web_search" to "Recherche Web","web_fetch" to "Lecture de la page","create_pdf" to "Création du PDF","create_document" to "Création du document Word","create_spreadsheet" to "Création du classeur","write_file" to "Écriture du fichier","edit" to "Modification du fichier","append" to "Ajout au fichier","read_file" to "Lecture du fichier","read_lines" to "Lecture de lignes","runtime_info" to "Inspection du système","list_dir" to "Lecture du dossier","glob" to "Recherche de fichiers","grep" to "Recherche dans les fichiers","todo" to "Suivi des étapes","analyze_csv" to "Analyse du tableau","check_syntax" to "Vérification de la syntaxe","code_outline" to "Structure du code","run_sql_tests" to "Tests SQL","run_python_tests" to "Tests Python","diff_files" to "Comparaison de fichiers","test_project" to "Tests du projet","skill_read" to "Lecture du skill","skill_list" to "Inventaire des skills")
    init{orientation=VERTICAL;id=R.id.activity_band;addView(lead);top.gravity=Gravity.CENTER_VERTICAL;top.minimumHeight=d(46);top.setPadding(d(3),0,d(5),0)
        top.addView(StudioGlyph(context,"steps",s.muted),LayoutParams(d(16),d(16)));title.setPadding(d(9),0,d(5),0);title.typeface=s.medium;title.maxWidth=(resources.displayMetrics.widthPixels*.66f).toInt();top.addView(title,LayoutParams(-2,-2).also{it.weight=0f});top.addView(arrow,LayoutParams(d(12),d(12)));top.addView(indicator,LayoutParams(d(14),d(14)).apply{marginStart=d(8)});addView(top);addView(panel);top.tag="turn-header";top.setOnClickListener{pin(top);expanded=!expanded;refreshHeader();if(expanded)refreshPage()else{serial++;closeOpen=null;panel.removeAllViews()}};top.isFocusable=true;top.background=ripple()}
    fun bind(summary:JSONObject,busy:Boolean){val changed=current.toString()!=summary.toString()||isWorking!=busy;current=summary;isWorking=busy;refreshHeader();if(expanded && changed)refreshPage()}
    private fun refreshHeader(){
        val first=current.optString("lead_tool");lead.visibility=if(first.isNotBlank())VISIBLE else GONE
        if(first.isNotBlank()){val cue=opening(first);if(lead.text!=cue){lead.text=cue;lead.contentDescription="Introduction de l’interface · $cue"}}
        val n=current.optInt("count");val names=current.optJSONObject("names")?:JSONObject();val fail=current.optInt("failed");val pending=(current.optJSONArray("pending")?.length()?:0)>0
        val groups=linkedMapOf<String,Int>();for(k in names.keys()){val type=when(k){"bash"->"cmd";"web_search"->"search";"web_fetch"->"page";"create_pdf","create_document","create_spreadsheet","write_file","download_file"->"file";"read_file","read_lines"->"read";else->"other"};groups[type]=(groups[type]?:0)+names.optInt(k)}
        fun label(type:String,num:Int):String{val p=num!=1;return when(type){"cmd"->if(p)"$num commandes" else "1 commande";"search"->if(p)"$num recherches Web" else "1 recherche Web";"page"->if(p)"$num pages lues" else "1 page lue";"file"->if(p)"$num fichiers produits" else "1 fichier produit";"read"->if(p)"$num fichiers lus" else "1 fichier lu";else->if(p)"$num actions" else "1 action"}}
        val summary=when{
            pending && isWorking->if(n<=1)"Action en cours…" else "$n actions · en cours…"
            pending->"$n action${if(n>1)"s" else ""} · résultat non confirmé"
            fail>0->"$n action${if(n>1)"s" else ""} · $fail échec${if(fail>1)"s" else ""}"
            n==0->"Notes de progression"
            groups.size==1 && groups.containsKey("cmd")->label("cmd",n)+if(n>1)" exécutées" else " exécutée"
            groups.size in 1..2 && "other" !in groups->groups.entries.joinToString(" · "){label(it.key,it.value)}
            n>1 && (groups["file"]?:0)>0->"$n actions · "+label("file",groups.getValue("file"))
            n==1->titles[names.keys().asSequence().firstOrNull()]?:"1 action effectuée"
            else->"$n actions effectuées"}
        indicator.visibility=if(isWorking)VISIBLE else GONE;title.text=summary;title.setTextColor(if(fail>0)s.error else s.muted);arrow.rotation=if(expanded)90f else 0f
        top.contentDescription=(if(expanded)"Replier l’activité" else "Afficher l’activité")+" · "+summary;panel.visibility=if(expanded)VISIBLE else GONE
    }
    private fun refreshPage(){val ticket=++serial;if(panel.childCount==0)panel.addView(text("Lecture des étapes…",12f));load(page){data->
        if(ticket!=serial || !expanded || !isAttachedToWindow)return@load
        closeOpen=null;panel.removeAllViews();if(data==null){val retry=text("Étapes indisponibles · réessayer",13f);a11y(retry,"Recharger les étapes"){refreshPage()};panel.addView(retry);return@load}
        page=data.getInt("page");val events=data.getJSONArray("events");for(i in 0 until events.length()){val e=events.getJSONObject(i);if(e.optString("kind")=="note"){panel.addView(text("Note de progression",11f,s.muted).apply{typeface=s.medium;setPadding(d(16),d(7),0,0)});val note=text(e.optString("note"),13f);note.setPadding(d(16),d(8),0,d(9));note.setTextIsSelectable(true);panel.addView(note)
                if(e.optBoolean("has_more")){val more=text("Lire la note complète ›",12f,s.clay).apply{minimumHeight=d(48);gravity=Gravity.CENTER_VERTICAL;setPadding(d(16),0,0,0)};var full:String?=null;var pos=0
                    fun draw(){val txt=full?:return;var end=minOf(txt.length,pos+2200);if(end<txt.length && Character.isHighSurrogate(txt[end-1]))end--;note.text=txt.substring(pos,end);pos=if(end<txt.length)end else 0;more.text=if(pos>0)"Lire la suite ›" else "‹ Début de la note";if(txt.length<=2200)more.visibility=GONE}
                    a11y(more,"Parcourir la note complète"){if(full!=null)draw()else detail(e.getLong("id")){v->if(ticket==serial && expanded && more.isAttachedToWindow && v?.has("note")==true){full=v.getString("note");draw()}}};panel.addView(more)}
            }else addStep(e,ticket)}
        val size=data.getInt("size");val pages=(data.getInt("total")+size-1)/size;if(pages>1){val nav=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL};fun control(t:String,delta:Int){val v=text(t,13f,s.clay).apply{gravity=Gravity.CENTER;minimumHeight=d(44)};a11y(v,t){page+=delta;openId=-1L;refreshPage()};nav.addView(v,LayoutParams(0,-2,1f))};if(page>0)control("‹ Précédentes",-1);nav.addView(text("${page+1} / $pages",12f));if(page+1<pages)control("Suivantes ›",1);panel.addView(nav)}
    }}
    private fun addStep(e:JSONObject,ticket:Int){val key=e.getLong("id");val name=e.optString("tool");val state=e.optString("state");val target=e.optString("target");val label=titles[name]?:name
        val frame=LinearLayout(context).apply{orientation=VERTICAL};val row=LinearLayout(context).apply{tag="step:$key";gravity=Gravity.CENTER_VERTICAL;minimumHeight=d(46);setPadding(0,d(6),d(4),d(6))};val mark=when(state){"pending"->if(isWorking)"◌" else "?";"ok"->"✓";"failed"->"!";else->"·"};row.addView(text(mark,14f,if(state=="failed")s.error else s.muted),LayoutParams(d(22),-2))
        val col=LinearLayout(context).apply{orientation=VERTICAL};col.addView(text(label,13.5f,s.ink).apply{typeface=s.medium});if(target.isNotBlank())col.addView(text(target,12f).apply{maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END;if(name=="bash")typeface=Typeface.MONOSPACE})
        val preview=e.optString("preview");if(preview.isNotBlank())col.addView(text(preview,12f).apply{maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END;setPadding(0,d(3),0,0)})
        row.addView(col,LayoutParams(0,-2,1f));val toggle=StudioGlyph(context,"right",s.muted);row.addView(toggle,LayoutParams(d(13),d(13)));frame.addView(row);val output=LinearLayout(context).apply{orientation=VERTICAL;setPadding(d(12),d(9),d(12),d(9));background=box(s.rail);visibility=GONE};frame.addView(output);panel.addView(frame)
        fun open(){closeOpen={output.visibility=GONE;toggle.rotation=0f};output.visibility=VISIBLE;toggle.rotation=90f;output.removeAllViews();output.addView(text("Lecture du résultat…",12f));detail(key){v->if(ticket!=serial || !output.isAttachedToWindow || openId!=key)return@detail;output.removeAllViews();if(v==null){output.addView(text("Détail indisponible.",13f));return@detail}
            val args=v.optJSONObject("parameters")?:JSONObject();val result=v.optJSONObject("result")?:JSONObject()
            fun field(t:String,value:String){output.addView(text(t,11f,s.muted).apply{typeface=s.medium;setPadding(0,d(3),0,d(4))});val full=value;var pos=0;val tx=text("",12f,s.ink).apply{typeface=Typeface.MONOSPACE;setTextIsSelectable(true)};output.addView(tx);val next=text("Lire la suite ›",12f,s.clay).apply{minimumHeight=d(44);gravity=Gravity.CENTER_VERTICAL};fun draw(){var end=minOf(full.length,pos+2500);if(end<full.length && Character.isHighSurrogate(full[end-1]))end--;tx.text=full.substring(pos,end);next.visibility=if(full.length>2500)VISIBLE else GONE;next.text=if(end<full.length)"Lire la suite ›" else "‹ Début";pos=if(end==full.length)0 else end};draw();a11y(next,"Parcourir $t"){draw()};output.addView(next)}
            val desc=v.optString("description");if(desc.isNotBlank())output.addView(text(desc,12.5f,s.muted).apply{setPadding(0,d(2),0,d(8))})
            field(if(name=="bash")"Commande" else "Paramètres",if(name=="bash" && args.has("command"))args.getString("command") else args.toString(2));field("Résultat",if(result.optBoolean("pending"))if(isWorking)"En cours…" else "Résultat non confirmé." else result.toString(2))}}
        val spoken=when(state){"ok"->"terminé";"pending"->if(isWorking)"en cours" else "non confirmé";"failed"->"échec";else->"état inconnu"};a11y(row,"Détails de l’outil $name · $spoken"){if(openId==key){openId=-1;closeOpen?.invoke();closeOpen=null}else{closeOpen?.invoke();openId=key;open()}};if(openId==key)open();panel.addView(View(context).apply{setBackgroundColor(s.edge)},LayoutParams(-1,d(1)))
    }
}
