package com.nemesis.apk

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

/** The phone drawer and tablet rail share one layout. Only the middle list owns history scrolling. */
internal class ConversationSidebar(
    ctx:Context, private val selected:String, private val sid:String?, private val previous:Position,
    private val go:(String)->Unit, private val open:(JSONObject)->Unit, private val options:(JSONObject)->Unit,
    close:(()->Unit)?,private val sectionKey:String=selected,private val project:String?=null
):LinearLayout(ctx){
    data class Position(val query:String="",val first:Int=0,val offset:Int=0)
    val positionKey=sectionKey+":"+project.orEmpty()
    private val ui=StudioDesign
    private val source=mutableListOf<JSONObject>();private var visible=listOf<JSONObject>()
    private var loaded=false
    private val search=EditText(ctx);private val threads=ListView(ctx);private val count=text("",12f,ui.muted)
    private val empty=text("Chargement…",14f,ui.muted)
    private fun dp(n:Int)=(resources.displayMetrics.density*n+.5f).toInt()
    private fun lp(w:Int=-1,h:Int=-2,weight:Float=0f)=LayoutParams(if(w<0)w else dp(w),if(h<0)h else dp(h),weight)
    private fun col()=LinearLayout(context).apply{orientation=VERTICAL}
    private fun row()=LinearLayout(context).apply{orientation=HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun text(s:String,size:Float,c:Int,bold:Boolean=false)=TextView(context).apply{text=s;textSize=size;setTextColor(c);includeFontPadding=false;if(bold)typeface=ui.medium}
    private fun shape(c:Int,r:Int,border:Int?=null)=GradientDrawable().apply{setColor(c);cornerRadius=dp(r).toFloat();border?.let{setStroke(dp(1),it)}}
    private fun bg(c:Int,r:Int=12)=RippleDrawable(ColorStateList.valueOf(0x22796b60),shape(c,r),shape(Color.WHITE,r))
    private fun gap(n:Int)=View(context).apply{layoutParams=lp(1,n)}
    private fun section(s:String)=text(s,10.5f,ui.muted,true).apply{letterSpacing=.10f}
    private fun line()=View(context).apply{setBackgroundColor(ui.edge);layoutParams=lp(-1,1)}
    private fun hideIme(){(context.getSystemService(Context.INPUT_METHOD_SERVICE)as InputMethodManager).hideSoftInputFromWindow(windowToken,0)}
    private fun iconButton(symbol:String,desc:String,fill:Int=Color.TRANSPARENT,click:()->Unit)=FrameLayout(context).apply{
        isFocusable=true;isClickable=true;contentDescription=desc;background=bg(fill)
        addView(StudioGlyph(context,symbol,ui.clay),FrameLayout.LayoutParams(dp(21),dp(21),Gravity.CENTER));setOnClickListener{click()}
    }
    private fun destination(key:String,name:String,compact:Boolean):View{
        val active=key==selected;val ink=if(active)ui.clay else ui.ink
        return row().apply{gravity=if(compact)Gravity.CENTER else Gravity.CENTER_VERTICAL;isFocusable=true;isClickable=true;isSelected=active;contentDescription=name;background=bg(if(active)ui.tint else Color.TRANSPARENT,10);minimumHeight=dp(48);setPadding(dp(if(compact)2 else 6),0,dp(2),0)
            if(!compact){addView(StudioGlyph(context,when(key){"automations"->"clock";"connectors"->"links";else->key},ink),lp(17,17));addView(View(context),lp(7,1))}
            addView(text(name,if(compact)14f else 13f,ink,active).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END;gravity=if(compact)Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL},lp(if(compact)-2 else 0,-2,if(compact)0f else 1f));setOnClickListener{hideIme();go(key)}
        }
    }
    // Edge sections scroll vertically only if a small landscape viewport, IME or large font needs it.
    private fun edgeBand(idValue:Int,inside:LinearLayout):ScrollView=ScrollView(context).apply{id=idValue;isFillViewport=true;isVerticalScrollBarEnabled=false;addView(inside);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES}
    private data class Holder(val name:TextView,val tag:TextView,val main:LinearLayout,val more:TextView)
    private val adapter=object:BaseAdapter(){
        override fun getCount()=visible.size
        override fun getItem(i:Int)=visible[i]
        override fun getItemId(i:Int)=i.toLong()
        override fun getView(i:Int,convert:View?,parent:ViewGroup):View{
            val shell=convert as? LinearLayout ?: row().apply{
                minimumHeight=dp(52);val a=text("",14f,ui.ink,true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END};val b=text("",11.5f,ui.muted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
                val titles=col().apply{gravity=Gravity.CENTER_VERTICAL;isFocusable=true;isClickable=true;setPadding(dp(10),dp(5),dp(4),dp(5));background=bg(Color.TRANSPARENT);addView(a);addView(gap(2));addView(b)}
                val more=text("⋯",21f,ui.muted).apply{gravity=Gravity.CENTER;isFocusable=true;isClickable=true;background=bg(Color.TRANSPARENT)};addView(titles,lp(0,-2,1f).apply{height=dp(52)});addView(more,lp(48,48));tag=Holder(a,b,titles,more)
            }
            val h=shell.tag as Holder;val t=getItem(i);val title=t.optString("title").ifBlank{"Nouvelle discussion"};val active=t.optString("id")==sid
            h.name.text=title;h.name.setTextColor(if(active)ui.clay else ui.ink);h.tag.text=buildList{add(if(sectionKey=="projects")t.optString("project_name").ifBlank{"Projet"} else if(t.optString("mode")=="chat")"Ancien Chat" else if(sectionKey=="code")"Code" else "Agent");if(t.optInt("pinned")==1)add("Épinglée");if(t.optInt("uncertain")==1)add("À vérifier")}.joinToString(" · ")
            shell.background=shape(if(active)ui.tint else Color.TRANSPARENT,12);h.main.contentDescription=title+", "+h.tag.text;h.main.setOnClickListener{hideIme();open(t)};h.main.setOnLongClickListener{hideIme();options(t);true};h.more.contentDescription="Options de la discussion $title";h.more.setOnClickListener{hideIme();options(t)};return shell
        }
    }
    init{
        orientation=VERTICAL;setBackgroundColor(ui.rail);isFocusableInTouchMode=true;requestFocus();isClickable=true
        val top=col().apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(4),dp(12),dp(4))}
        val quick=row();search.apply{id=R.id.sidebar_search;hint="Rechercher…";contentDescription="Rechercher une discussion";textSize=14f;setSingleLine(true);imeOptions=EditorInfo.IME_ACTION_SEARCH;setTextColor(ui.ink);setHintTextColor(ui.muted);setPadding(dp(12),0,dp(8),0);background=shape(ui.surface,13,ui.edge);setText(previous.query);setSelection(length());setOnEditorActionListener{_,a,_->if(a==EditorInfo.IME_ACTION_SEARCH){hideIme();true}else false}}
        quick.addView(search,lp(0,48,1f));quick.addView(View(context),lp(5,1));quick.addView(iconButton("new","Nouvelle discussion",ui.tint){hideIme();go("new")},lp(48,48));if(close!=null)quick.addView(iconButton("close","Fermer le menu"){hideIme();close()},lp(48,48));top.addView(quick);top.addView(gap(6))
        val modes=row().apply{background=shape(ui.surface,12,ui.edge)};for((key,title) in listOf("agent" to "Agent","code" to "Code","projects" to "Projets"))modes.addView(destination(key,title,true),lp(0,-2,1f));top.addView(modes)
        addView(edgeBand(R.id.sidebar_quick,top),lp(-1,0,1f));addView(line())
        val mid=col().apply{id=R.id.sidebar_history;setPadding(dp(12),dp(4),dp(12),dp(3));importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES}
        val head=row().apply{setPadding(dp(8),0,dp(7),0);minimumHeight=dp(31)};head.addView(text(when(sectionKey){"code"->"Discussions Code";"projects"->if(project!=null)"Discussions du projet" else "Discussions des projets";else->"Discussions Agent"},15f,ui.ink,true),lp(0,-2,1f));head.addView(count);mid.addView(head)
        val stage=FrameLayout(context);threads.apply{id=R.id.sidebar_threads;divider=null;isVerticalScrollBarEnabled=true;isFastScrollEnabled=true;selector=ColorDrawable(Color.TRANSPARENT);this.adapter=this@ConversationSidebar.adapter;scrollBarStyle=View.SCROLLBARS_INSIDE_OVERLAY};stage.addView(threads,FrameLayout.LayoutParams(-1,-1));empty.apply{gravity=Gravity.CENTER;setPadding(dp(10),dp(6),dp(10),dp(6))};stage.addView(empty,FrameLayout.LayoutParams(-1,-1));threads.emptyView=empty;mid.addView(stage,lp(-1,0,1f));addView(mid,lp(-1,0,2f));addView(line())
        val foot=col().apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(3),dp(12),dp(3))};foot.addView(section("OUTILS").apply{setPadding(dp(6),0,0,0)});foot.addView(gap(2));for(pair in listOf(listOf("automations" to "Automatisations","connectors" to "Connecteurs"),listOf("files" to "Fichiers","settings" to "Paramètres"))){val r=row();pair.forEach{(key,title)->r.addView(destination(key,title,false),lp(0,-2,1f))};foot.addView(r)};addView(edgeBand(R.id.sidebar_tools,foot),lp(-1,0,1f))
        search.addTextChangedListener(object:TextWatcher{override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,a:Int){};override fun afterTextChanged(s:Editable?){};override fun onTextChanged(s:CharSequence?,st:Int,b:Int,c:Int){filter();threads.setSelection(0)}})
    }
    fun bind(items:JSONArray){source.clear();for(i in 0 until items.length()){val t=items.optJSONObject(i)?:continue;val own=when(sectionKey){"projects"->!t.isNull("project_id") && (project==null || t.optString("project_id")==project);"code"->t.isNull("project_id") && t.optString("mode")=="code";else->t.isNull("project_id") && t.optString("mode") in setOf("work","chat")};if(own)source.add(t)};loaded=true;filter();if(previous.query==search.text.toString()&&visible.isNotEmpty())threads.setSelectionFromTop(previous.first.coerceIn(0,visible.lastIndex),previous.offset)}
    fun failed(){loaded=true;source.clear();filter();empty.text="Historique indisponible. Rouvrez le menu."}
    private fun filter(){val q=search.text.toString().trim();visible=if(q.isEmpty())source.toList()else source.filter{it.optString("title").contains(q,true)};count.text=if(loaded)visible.size.toString()else "";empty.text=if(!loaded)"Chargement…"else if(q.isEmpty())"Aucune discussion pour le moment." else "Aucune discussion trouvée.";adapter.notifyDataSetChanged()}
    fun position()=if(loaded)Position(search.text.toString(),threads.firstVisiblePosition.coerceAtLeast(0),threads.getChildAt(0)?.top?:0)else previous.copy(query=search.text.toString())
}
