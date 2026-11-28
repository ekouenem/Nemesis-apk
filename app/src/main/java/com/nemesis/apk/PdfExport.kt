package com.nemesis.apk

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream

/** Render actual A4 pages with Android's Unicode shaping and reopen the result before publishing it. */
object PdfExport {
    @JvmStatic fun pageImage(path:String,number:Int):String=ParcelFileDescriptor.open(File(path),ParcelFileDescriptor.MODE_READ_ONLY).use{fd->PdfRenderer(fd).use{r->require(number in 1..r.pageCount);r.openPage(number-1).use{p->
        val scale=minOf(1440.0/p.width.coerceAtLeast(1),1800.0/p.height.coerceAtLeast(1),2.0);val bmp=android.graphics.Bitmap.createBitmap(maxOf(1,(p.width*scale).toInt()),maxOf(1,(p.height*scale).toInt()),android.graphics.Bitmap.Config.ARGB_8888)
        try{bmp.eraseColor(Color.WHITE);p.render(bmp,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);java.io.ByteArrayOutputStream().use{o->check(bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG,82,o));android.util.Base64.encodeToString(o.toByteArray(),android.util.Base64.NO_WRAP)}}finally{bmp.recycle()}
    }}}
    @JvmStatic fun pages(path:String):Int=ParcelFileDescriptor.open(File(path),ParcelFileDescriptor.MODE_READ_ONLY).use{fd->PdfRenderer(fd).use{it.pageCount}}
    @JvmStatic fun write(path:String,title:String,paragraphs:String):Int {
        val file=File(path);require(file.isFile && file.parentFile?.canonicalFile?.name=="nemesis-xfer" && file.name.startsWith("pdf-"))
        val list=JSONArray(paragraphs);require(title.isNotBlank() && title.length<=480 && list.length() in 1..300 && paragraphs.length<=240000)
        val body=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{typeface=Typeface.create("sans-serif",Typeface.NORMAL);textSize=11.5f;color=Color.rgb(39,41,43)}
        val heading=TextPaint(body).apply{typeface=Typeface.create("serif",Typeface.BOLD);textSize=24f}
        val meta=Paint(Paint.ANTI_ALIAS_FLAG).apply{typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);textSize=8f;color=Color.rgb(99,95,90)}
        val left=48;val width=499;val bottom=774;var number=0
        val doc=PdfDocument();try{
            var page:PdfDocument.Page?=null;var y=64
            fun end(){page?.let{doc.finishPage(it)};page=null}
            fun start(){end();require(number<150){"Document supérieur à 150 pages."};number++;page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,number).create());val c=page!!.canvas;c.drawColor(Color.WHITE);c.drawText("NEMESIS",left.toFloat(),39f,meta);c.drawLine(48f,47f,547f,47f,Paint().apply{color=Color.rgb(218,215,210)});c.drawText("$number",525f,810f,meta);y=65}
            fun block(text:String,style:TextPaint,after:Int){
                val layout=StaticLayout.Builder.obtain(text,0,text.length,style,width).setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).setLineSpacing(2f,1f).build()
                var line=0
                while(line<layout.lineCount){
                    if(page==null || bottom-y < layout.getLineBottom(line)-layout.getLineTop(line))start()
                    val from=layout.getLineTop(line);var until=line+1
                    while(until<layout.lineCount && layout.getLineBottom(until)-from<=bottom-y)until++
                    val used=layout.getLineBottom(until-1)-from;val c=page!!.canvas;c.save();c.translate(left.toFloat(),y.toFloat());c.clipRect(0,0,width,used);c.translate(0f,-from.toFloat());layout.draw(c);c.restore();y+=used;line=until
                };y+=after
            }
            try{block(title,heading,18);for(i in 0 until list.length())block(list.getString(i),body,9);end();FileOutputStream(file).use{doc.writeTo(it)}}finally{end()}
        }finally{doc.close()}
        require(file.length()>100);ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use{fd->PdfRenderer(fd).use{check(it.pageCount==number && number>0);it.openPage(number-1).use{p->check(p.width>0 && p.height>0)}}};return number
    }
}
