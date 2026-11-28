package com.nemesis.apk

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import kotlin.math.min

/** Local design tokens; no web fonts or external icon dependencies. */
internal object StudioDesign {
    val paper=0xfffaf8f4.toInt(); val surface=0xfffffefa.toInt(); val rail=0xfff2efe9.toInt()
    val ink=0xff272721.toInt(); val muted=0xff67645e.toInt(); val edge=0xffdedad2.toInt()
    val clay=0xffa24932.toInt(); val tint=0xfff4e8df.toInt(); val error=0xff963f35.toInt()
    val display:Typeface=Typeface.create("serif",Typeface.NORMAL)
    val medium:Typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
}

/** Vector symbols on a 24-unit grid. Name/content description belongs to the enclosing control. */
internal class StudioGlyph(context:Context,private val symbol:String,private val color:Int):View(context){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
    private val shape=Path()
    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(c:Canvas){super.onDraw(c);val side=min(width-paddingLeft-paddingRight,height-paddingTop-paddingBottom).toFloat();if(side<=0)return;c.save();c.translate((width-side)/2,(height-side)/2);c.scale(side/24,side/24);p.color=color;p.strokeWidth=1.65f;p.style=Paint.Style.STROKE
        fun path(vararg pts:Float){shape.reset();shape.moveTo(pts[0],pts[1]);var i=2;while(i<pts.size){shape.lineTo(pts[i],pts[i+1]);i+=2};c.drawPath(shape,p)}
        fun rect(x:Float,y:Float,w:Float,h:Float,r:Float=2f){c.drawRoundRect(x,y,x+w,y+h,r,r,p)}
        when(symbol){
            "mark"->{p.style=Paint.Style.FILL;path(1f,17.5f,7.6f,4f,12.3f,6.5f,5.8f,20f,1f,17.5f);path(8.3f,8.6f,11.7f,5.6f,16.4f,15.6f,12.8f,19f,8.3f,8.6f);path(12.8f,18.1f,18.9f,4f,23.3f,6.4f,17.3f,20.1f,12.8f,18.1f)}
            "steps"->{path(3f,7f,5f,9f,8f,5f);path(11f,7f,21f,7f);path(3f,15f,5f,17f,8f,13f);path(11f,15f,21f,15f)}
            "copy"->{rect(8f,7f,12f,14f);path(15f,4f,5f,4f,5f,17f)}
            "menu"->{path(4f,7f,20f,7f);path(4f,12f,16f,12f);path(4f,17f,20f,17f)}
            "new","edit"->{path(13f,5f,6f,5f,4f,7f,4f,18f,6f,20f,17f,20f,19f,18f,19f,12f);path(10f,15f,11f,11f,18.6f,3.4f,21f,5.8f,13.4f,13.5f,10f,15f)}
            "agent","chat"->{rect(3f,4f,18f,13.5f,4f);path(7f,17.5f,6f,21f,11f,17.5f);path(7f,9f,16f,9f);path(7f,12.5f,13f,12.5f)}
            "projects"->{rect(3.5f,3.5f,7f,7f);rect(13.5f,3.5f,7f,7f);rect(3.5f,13.5f,7f,7f);rect(13.5f,13.5f,7f,7f)}
            "code"->{path(7.5f,7f,3f,12f,7.5f,17f);path(16.5f,7f,21f,12f,16.5f,17f);path(13.7f,5f,10.3f,19f)}
            "files"->{path(3f,8f,3f,5f,9f,5f,11.8f,8f,20f,8f,21f,9f,21f,18f,19.5f,19.5f,4.5f,19.5f,3f,18f,3f,8f);path(3f,9f,11f,9f)}
            "file"->{path(6f,3f,14f,3f,19f,8f,19f,21f,6f,21f,6f,3f);path(14f,3f,14f,8f,19f,8f);path(9f,13f,16f,13f);path(9f,16f,14f,16f)}
            "close"->{path(6f,6f,18f,18f);path(18f,6f,6f,18f)}
            "plus"->{path(5f,12f,19f,12f);path(12f,5f,12f,19f)}
            "up"->{path(12f,19f,12f,5f);path(6.2f,11f,12f,5f,17.8f,11f)}
            "right"->path(9f,5f,16f,12f,9f,19f)
            "clock"->{c.drawCircle(12f,12f,8.5f,p);path(12f,7f,12f,12f,15.7f,14f)}
            "settings"->{path(4f,7f,20f,7f);path(4f,16.5f,20f,16.5f);p.style=Paint.Style.FILL;c.drawCircle(9f,7f,2.7f,p);c.drawCircle(15f,16.5f,2.7f,p)}
            "links"->{path(4f,8f,17f,8f,14f,5f);path(20f,16f,7f,16f,10f,19f)}
            "book"->{rect(4f,4f,16f,16f);path(8f,4f,8f,20f);path(11f,9f,16f,9f)}
            else->{c.drawCircle(12f,12f,8f,p);p.style=Paint.Style.FILL;c.drawCircle(12f,12f,2f,p)}
        };c.restore()
    }
}
