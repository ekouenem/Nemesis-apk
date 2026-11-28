package com.nemesis.apk

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ScrollView
import kotlin.math.abs

/** Tail-follow is a reading intent, not simply an old scrollY. A finger always wins over layout. */
internal class TranscriptScroll(context: Context) : ScrollView(context) {
    data class Position(val follow:Boolean, val message:Long, val offset:Int, val fallback:Int)
    var pick:(Int)->Pair<Long,Int>? = { null }
    var topOf:(Long)->Int? = { null }
    var positionChanged:()->Unit = {}
    var following=true
        private set
    private var pending:Position?=null
    private var internalMove=false
    private data class Pin(val resolve:()->View?,val viewportY:Int)
    private var inspection:Pin?=null
    private fun localY(v:View):Int { val a=IntArray(2);val b=IntArray(2);v.getLocationOnScreen(a);getLocationOnScreen(b);return a[1]-b[1] }
    private var held=false
    private var moved=false
    private var yDown=0f
    private val slack=(6*resources.displayMetrics.density+.5f).toInt()
    private val slop=ViewConfiguration.get(context).scaledTouchSlop
    init { isFillViewport=true; clipToPadding=false; isSmoothScrollingEnabled=false }
    private fun endY()=((getChildAt(0)?.height?:0)-height+paddingTop+paddingBottom).coerceAtLeast(0)
    fun mark():Position {
        val p=pick(scrollY)
        return Position(following,p?.first?:0,scrollY-(p?.second?:0),scrollY)
    }
    fun inspectHere(){inspection=null;following=false;pending=mark()}
    /** Pin the actual disclosure, which may be BELOW an open sibling that is about to shrink. */
    fun inspectControl(v:View,resolve:()->View?){
        following=false;pending=mark();val y=localY(v)
        inspection=Pin(resolve,if(y in 0 until height) minOf(y,(height-v.height-minOf(height/6,(58*resources.displayMetrics.density).toInt())).coerceAtLeast(0)) else y)
    }
    override fun computeScrollDeltaToGetChildRectOnScreen(rect:Rect):Int=if(inspection!=null)0 else super.computeScrollDeltaToGetChildRectOnScreen(rect)
    override fun requestChildRectangleOnScreen(child:View,rectangle:Rect,immediate:Boolean):Boolean=if(inspection!=null)false else super.requestChildRectangleOnScreen(child,rectangle,immediate)
    override fun onGenericMotionEvent(event:MotionEvent):Boolean{if(event.actionMasked==MotionEvent.ACTION_SCROLL)inspection=null;return super.onGenericMotionEvent(event)}
    fun beforeChange(){if(!following && pending==null && !held)pending=mark()}
    fun restore(p:Position?){if(p!=null){following=p.follow;pending=p}}
    fun followEnd(){inspection=null;following=true;pending=null;internalMove=true;try{super.scrollTo(0,endY())}finally{internalMove=false};positionChanged()}
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        val at=pending ?: if(!following && isLaidOut && !held)mark() else null
        pending=null;internalMove=true
        try {
            super.onLayout(changed,l,t,r,b)
            if(!held){
                val pin=inspection;val target=pin?.resolve?.invoke()?.takeIf{it.isAttachedToWindow && it.isShown}
                val dest=if(pin!=null && target!=null)scrollY+localY(target)-pin.viewportY else if(following)endY() else at?.let { a->topOf(a.message)?.let{it+a.offset}?:a.fallback }
                if(dest!=null && dest!=scrollY)super.scrollTo(0,dest.coerceIn(0,endY()))
            }
        } finally{internalMove=false}
        positionChanged()
    }
    override fun onScrollChanged(x:Int,y:Int,ox:Int,oy:Int){
        super.onScrollChanged(x,y,ox,oy)
        if(!internalMove && isLaidOut && y!=oy){following=inspection==null && endY()-y<=slack && !(held && y<oy);pending=null}
        positionChanged()
    }
    override fun dispatchTouchEvent(event:MotionEvent):Boolean {
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{held=true;moved=false;yDown=event.y;pending=null}
            MotionEvent.ACTION_MOVE->if(abs(event.y-yDown)>slop){inspection=null;moved=true}
        }
        val consumed=super.dispatchTouchEvent(event)
        if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL){
            held=false;if(moved)following=endY()-scrollY<=slack
            if(moved && following)followEnd() else positionChanged()
        }
        return consumed
    }
}
