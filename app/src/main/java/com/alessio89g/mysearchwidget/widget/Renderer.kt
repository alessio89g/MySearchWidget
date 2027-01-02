package com.alessio89g.mysearchwidget.widget

import com.alessio89g.mysearchwidget.i18n.AppLanguage
import com.alessio89g.mysearchwidget.i18n.placeholderText
import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.text.*
import android.text.style.MetricAffectingSpan
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.*
import com.alessio89g.mysearchwidget.R
import com.alessio89g.mysearchwidget.data.*
import com.alessio89g.mysearchwidget.icons.IconCatalog
import kotlin.math.*

data class SessionText(val text:String,val cursor:Int=text.length,val editing:Boolean=true,val cursorVisible:Boolean=true,val scrollOffset:Float?=null,val editorPaint:TextPaint?=null,val editorScale:Float=1f,val savedDraft:Boolean=false,val selectionEnd:Int=cursor) {
 val hasSelection get()=cursor!=selectionEnd
}
object Renderer {
 fun cursorColor(context:Context,config:WidgetConfig,idle:Boolean):Int {
  val dark=dark(context,config)
  val c=ModeSettings.resolve(config,dark)
  val colors=if(idle)c.idleCursorColors else c.queryCursorColors
  val custom=if(dark)colors.dark else colors.light
  if(!c.dynamic && custom.isNotEmpty())return Color.parseColor(custom)
  return if(c.dynamic)(if(dark)dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).primary.toArgb()
   else Color.parseColor(if(dark)"#B8B3A1" else "#48463B")
 }

 fun dark(context:Context,c:WidgetConfig)=c.theme=="dark" || (c.theme=="system" && context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES)
 fun render(baseContext:Context,config:WidgetConfig,widthDp:Int,session:SessionText?=null,engine:Engine?=null,idleCaret:Boolean=true):Bitmap {
  val context=AppLanguage.context(baseContext)
  val density=context.resources.displayMetrics.density.coerceAtMost(3f)
  val width=widthDp.coerceIn(180,1000)
  val c=ModeSettings.resolve(config,dark(context,config)).fitOuter(width.toFloat())
  val dimensions=ElementLayout(width.toFloat(),c)
  val bitmap=Bitmap.createBitmap((width*density).roundToInt(),(c.heightDp*density).roundToInt(),Bitmap.Config.ARGB_8888)
  val canvas=Canvas(bitmap);canvas.scale(density,density)
  fun Bounds.rect()=RectF(left,top,right,bottom)
  val dark=dark(context,c)
  val scheme=if(dark)dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
  val on=if(c.dynamic)scheme.primary.toArgb() else Color.parseColor(if(dark)"#B8B3A1" else "#48463B")
  val outer=if(c.dynamic)scheme.secondaryContainer.toArgb() else Color.parseColor(if(dark)"#474645" else "#E5E2DA")
  val field=if(dark)Color.BLACK else if(c.dynamic)scheme.surfaceContainerLowest.toArgb() else Color.WHITE
  fun surface(s:Surface,rect:RectF,fallback:Int) {
   val tone=if(dark)s.dark else s.light
   val color=if(c.dynamic || tone.color.isEmpty())fallback else Color.parseColor(tone.color)
   val paint=Paint(3).apply { this.color=color;alpha=(Color.alpha(color)*tone.opacity).roundToInt() }
   if(!c.dynamic && tone.gradient.enabled){paint.shader=gradient(tone.gradient,rect);paint.alpha=(255*tone.opacity).roundToInt()}
   // RemoteViews cannot request a backdrop blur or sample wallpaper. Applying RenderEffect
   // to our bitmap would blur the content, not the background. Always use the truthful host fallback.
   canvas.drawPath(shape(rect,s),paint)
  }
  fun ink(light:String,darkColor:String)= (if(dark)darkColor else light).let { if(c.dynamic || it.isEmpty())on else Color.parseColor(it) }
  fun drawText() {
  val textStyle=if(session!=null)c.query else c.hint
  val text=session?.text ?: placeholderText(c,engine)
  val idle=session==null && c.idleCursor && !c.googleInput
  val caretGap=if(idle)3f*dimensions.textScale else 0f
  val start=dimensions.textLeft+caretGap;val end=dimensions.textRight;val available=(end-start).coerceAtLeast(1f)
  fun styledPaint(p:TextPaint,style:com.alessio89g.mysearchwidget.data.TextStyle) {
   val face=c.assets[style.font]?.let {runCatching {Assets.font(context,it)}.getOrNull()} ?: context.resources.getFont(R.font.google_sans)
   p.color=ink(style.light,style.dark);p.typeface=Typeface.create(face,style.weight,style.italic)
   p.textSize=style.size*context.resources.configuration.fontScale*dimensions.textScale;p.isUnderlineText=style.underline;p.isStrikeThruText=style.strike
   val gr=if(dark)style.darkGradient else style.lightGradient
   p.shader=if(!c.dynamic && gr.enabled)gradient(gr,RectF(0f,0f,available.coerceAtLeast(1f),dimensions.field.height)) else null
  }
  val metricScale=if(session?.editorPaint!=null)session.editorScale else 1f
  val paint=TextPaint(3).apply {
   styledPaint(this,textStyle)
   session?.editorPaint?.let {native->
    val ink=color;val gradient=shader
    set(native);color=ink;shader=gradient
    isUnderlineText=textStyle.underline;isStrikeThruText=textStyle.strike
   }
  }
  // TextLine also calls updateDrawState while measuring. Never query the layout
  // from that callback: it would recursively measure the same span.
  val rangeShaders=mutableMapOf<TextRun,Shader>()
  val rich=SpannableString(text.replace('\n',' '))
  if(session==null)c.hintRuns.forEach {run->
   if(run.start<rich.length && run.end>run.start)rich.setSpan(object:MetricAffectingSpan(){
    override fun updateMeasureState(p:TextPaint){styledPaint(p,run.style)}
    override fun updateDrawState(p:TextPaint){
     styledPaint(p,run.style)
     rangeShaders[run]?.let {p.shader=it}
    }
   },run.start,run.end.coerceAtMost(rich.length),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
  }
  val display=if(session==null || !session.editing)TextUtils.ellipsize(rich,paint,available,TextUtils.TruncateAt.END) else rich
  val layout=StaticLayout.Builder.obtain(display,0,display.length,paint,ceil(Layout.getDesiredWidth(display,paint).coerceAtLeast(available*metricScale)).toInt().coerceIn(1,100000))
   .setIncludePad(false).setMaxLines(1).build()
  // Resolve gradient geometry once, outside span callbacks. Measurement can
  // safely revisit spans because their callbacks only read cached shaders.
  if(session==null && !c.dynamic)c.hintRuns.forEach {run->
   val gr=if(dark)run.style.darkGradient else run.style.lightGradient
   if(gr.enabled && run.start<layout.text.length) {
    val a=layout.getPrimaryHorizontal(run.start)
    val b=layout.getPrimaryHorizontal(run.end.coerceAtMost(layout.text.length))
    rangeShaders[run]=gradient(gr,RectF(min(a,b),0f,max(a,b).coerceAtLeast(min(a,b)+1f),layout.height.toFloat()))
   }
  }
  val textGradient=if(dark)textStyle.darkGradient else textStyle.lightGradient
  if(!c.dynamic && textGradient.enabled)paint.shader=gradient(textGradient,RectF(0f,0f,layout.getLineWidth(0).coerceAtLeast(1f),layout.height.toFloat()))
  val cursor=session?.cursor?.coerceIn(0,text.length) ?: 0
  val advance=if(session?.editing==true)layout.getPrimaryHorizontal(cursor) else 0f
  val shift=if(session?.editing==true)session.scrollOffset ?: max(0f,advance/metricScale-available+2*dimensions.textScale) else 0f
  canvas.save();canvas.clipRect(dimensions.textLeft,dimensions.textTop,end,dimensions.textBottom)
  canvas.translate(start-shift,dimensions.textCenterY-layout.height/(2f*metricScale))
  canvas.scale(1f/metricScale,1f/metricScale)
  if(session?.savedDraft==true && session.hasSelection) {
   val selection=Path()
   val endOffset=session.selectionEnd.coerceIn(0,text.length)
   layout.getSelectionPath(min(cursor,endOffset),max(cursor,endOffset),selection)
   canvas.drawPath(selection,Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color=cursorColor(context,c,false)
    alpha=85
   })
  }
  layout.draw(canvas)
  if(idle && idleCaret)canvas.drawRect(-caretGap,0f,-caretGap+dimensions.textScale,layout.height.toFloat(),Paint(3).apply {color=cursorColor(context,c,true)})
  if(session?.editing==true && session.cursorVisible && !session.hasSelection) {
   val caret=if(session.savedDraft){
    val visibleAdvance=(advance/metricScale-shift).coerceIn(0f,(available-dimensions.textScale).coerceAtLeast(0f))
    (visibleAdvance+shift)*metricScale
   } else advance
   canvas.drawRect(caret,0f,caret+dimensions.textScale*metricScale,layout.height.toFloat(),Paint(3).apply {color=cursorColor(context,c,false)})
  }
  canvas.restore()
  if(session?.savedDraft==true && (c.idleCursor || session.hasSelection)) {
   val radius=(4f*dimensions.textScale).coerceAtMost(min(width.toFloat(),dimensions.height)/2f)
   val y=(dimensions.textCenterY+layout.height/(2f*metricScale)+radius).coerceIn(radius,dimensions.height-radius)
   val handlePaint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=cursorColor(context,c,false)}
   fun drawHandle(horizontal:Float) {
    val position=start+horizontal/metricScale-shift
    if(session.hasSelection && position !in start..end)return
    val x=position.coerceIn(start,end.coerceAtLeast(start)).coerceIn(radius,width-radius)
    val handle=Path().apply {
     moveTo(x,y-radius*1.6f)
     lineTo(x-radius*.8f,y-radius*.3f)
     lineTo(x+radius*.8f,y-radius*.3f)
     close()
    }
    canvas.drawPath(handle,handlePaint)
    canvas.drawCircle(x,y,radius,handlePaint)
   }
   drawHandle(advance)
   if(session.hasSelection)drawHandle(layout.getPrimaryHorizontal(session.selectionEnd.coerceIn(0,text.length)))
  }
  }
  for(layer in c.visibleLayers())when(layer) {
   "outer"->surface(c.outer,dimensions.outer.rect(),outer)
   "field"->surface(c.field,dimensions.field.rect(),field)
   "logo"->drawIcon(canvas,c,c.logo.icon,dimensions.logo.rect(),ink(c.logo.icon.light,c.logo.icon.dark),dark)
   "text"->drawText()
   else->{val i=layer.last().digitToInt();val slot=c.buttons[i]
    if(layer.startsWith("button"))surface(slot.surface,dimensions.buttonBounds[i].rect(),field)
    else drawIcon(canvas,c,slot.icon,dimensions.iconBounds[i].rect(),ink(slot.icon.light,slot.icon.dark),dark)
   }
  }
  return bitmap
 }
 fun shape(r:RectF,s:Surface):Path {
  ButtonOutlines.path(s.shape,r)?.let {return it}
  val path=Path()
  when(s.shape) {
   "squircle" -> {
    // Analytic superellipse; other named shapes use reference-derived contours.
    for(i in 0..240) {
     val t=i*2*PI/240;val co=cos(t);val si=sin(t)
     val x=r.centerX()+r.width()/2*sign(co)*sqrt(abs(co))
     val y=r.centerY()+r.height()/2*sign(si)*sqrt(abs(si))
     if(i==0)path.moveTo(x.toFloat(),y.toFloat()) else path.lineTo(x.toFloat(),y.toFloat())
    };path.close()
   }
   else -> path.addRoundRect(r,r.height()/2*s.rounding/100,r.height()/2*s.rounding/100,Path.Direction.CW)
  };return path
 }
 fun gradient(g:Gradient,r:RectF):Shader {
  val rad=Math.toRadians(g.angle.toDouble());val dx=cos(rad).toFloat();val dy=sin(rad).toFloat()
  val extent=(abs(r.width()*dx)+abs(r.height()*dy))/2
  return LinearGradient(r.centerX()-dx*extent,r.centerY()-dy*extent,r.centerX()+dx*extent,r.centerY()+dy*extent,Color.parseColor(g.start),Color.parseColor(g.end),Shader.TileMode.CLAMP)
 }
 private fun drawIcon(canvas:Canvas,c:WidgetConfig,s:IconSpec,r:RectF,color:Int,darkIcon:Boolean) {
  if(!s.monochrome){drawIconSolid(canvas,c,s,r,color);return}
  val gr=if(darkIcon) s.darkGradient else s.lightGradient
  if(c.dynamic || !gr.enabled){drawIconSolid(canvas,c,s,r,color);return}
  val layer=canvas.saveLayer(r,null)
  drawIconSolid(canvas,c,s,r,Color.WHITE)
  canvas.drawRect(r,Paint(3).apply {shader=gradient(gr,r);xfermode=PorterDuffXfermode(PorterDuff.Mode.SRC_IN)})
  canvas.restoreToCount(layer)
 }
 private fun drawIconSolid(canvas:Canvas,c:WidgetConfig,s:IconSpec,r:RectF,color:Int) {
  val p=Paint(3).apply { this.color=if(s.monochrome)color else Color.WHITE }
  val asset=c.assets[s.asset]
  if(asset!=null) { (if(s.outline)Assets.outlinedBitmap(asset,s.keepOuterOutline) else if(s.monochrome)Assets.monochromeBitmap(asset) else Assets.bitmap(asset))?.let { b ->
   if(s.monochrome)p.colorFilter=PorterDuffColorFilter(color,PorterDuff.Mode.SRC_IN)
   val scale=min(r.width()/b.width,r.height()/b.height);val w=b.width*scale;val h=b.height*scale
   canvas.drawBitmap(b,null,RectF(r.centerX()-w/2,r.centerY()-h/2,r.centerX()+w/2,r.centerY()+h/2),p)
  };return }
  canvas.save();canvas.translate(r.left,r.top);canvas.scale(r.width()/24,r.height()/24)
  when(s.name) {
   "Google" -> {
    val path=PathParser().parsePathString("M12,2 C6.48,2 2,6.48 2,12 C2,17.52 6.48,22 12,22 C17.77,22 21.6,17.95 21.6,12.23 C21.6,11.52 21.54,10.84 21.42,10.18 L12,10.18 L12,14.06 L17.38,14.06 C16.67,16.67 14.8,18 12,18 C8.69,18 6,15.31 6,12 C6,8.69 8.69,6 12,6 C13.47,6 14.79,6.5 15.83,7.48 L18.7,4.61 C16.95,2.98 14.68,2 12,2 Z").toPath().asAndroidPath()
    if(s.monochrome)canvas.drawPath(path,p) else {
     // Keep the existing G silhouette, with its four native brand colors.
     canvas.save();canvas.clipPath(path)
     p.color=Color.rgb(234,67,53);canvas.drawPaint(p)
     p.color=Color.rgb(251,188,5)
     canvas.drawPath(Path().apply {moveTo(0f,5f);lineTo(6.4f,9.1f);lineTo(6.4f,14.9f);lineTo(0f,19f);close()},p)
     p.color=Color.rgb(52,168,83)
     canvas.drawPath(Path().apply {moveTo(0f,19f);lineTo(6.4f,14.9f);lineTo(12f,15f);lineTo(24f,23f);lineTo(0f,23f);close()},p)
     p.color=Color.rgb(66,133,244)
     canvas.drawPath(Path().apply {moveTo(12f,10.18f);lineTo(24f,10.18f);lineTo(24f,23f);lineTo(12f,15f);close()},p)
     canvas.restore()
    }
   }
   "Chrome" -> {
    if(!s.monochrome) {
     // Native red/yellow/green blades and blue center, independent of theme.
     canvas.save();canvas.clipPath(Path().apply {addCircle(12f,12f,11f,Path.Direction.CW)})
     val colors=intArrayOf(Color.rgb(234,67,53),Color.rgb(251,188,5),Color.rgb(52,168,83))
     for(i in 0..2) {
      canvas.save();canvas.rotate(i*120f,12f,12f);p.color=colors[i]
      canvas.drawPath(Path().apply {moveTo(12f,12f);lineTo(9.4f,7.5f);lineTo(30f,7.5f);lineTo(30f,-10f);lineTo(-10f,-10f);lineTo(-10f,12f);close()},p)
      canvas.restore()
     }
     p.color=Color.WHITE;canvas.drawCircle(12f,12f,5f,p)
     p.color=Color.rgb(66,133,244);canvas.drawCircle(12f,12f,4f,p)
     canvas.restore()
    } else {
    val layer=canvas.saveLayer(0f,0f,24f,24f,null)
    canvas.drawCircle(12f,12f,11f,p)
    p.style=Paint.Style.STROKE;p.strokeWidth=1.1f;p.xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    canvas.drawCircle(12f,12f,4.5f,p)
    for(i in 0..2) { canvas.save();canvas.rotate(i*120f,12f,12f);canvas.drawLine(12f,7.5f,23f,7.5f,p);canvas.restore() }
    p.xfermode=null;canvas.restoreToCount(layer)
    }
   }
   else -> {
    val vector=IconCatalog.vector(s.name,s.outline)
    fun group(g:VectorGroup) {
     canvas.save();canvas.translate(g.translationX+g.pivotX,g.translationY+g.pivotY);canvas.rotate(g.rotation);canvas.scale(g.scaleX,g.scaleY);canvas.translate(-g.pivotX,-g.pivotY)
     for(node in g) when(node) {
      is VectorGroup -> group(node)
      is VectorPath -> {
       val path=PathParser().addPathNodes(node.pathData).toPath().asAndroidPath()
       p.style=Paint.Style.FILL
       p.color=if(s.monochrome)color else (node.fill as? androidx.compose.ui.graphics.SolidColor)?.value?.toArgb() ?: Color.BLACK
       p.alpha=(Color.alpha(p.color)*node.fillAlpha).roundToInt()
       if(node.fill!=null)canvas.drawPath(path,p)
      }
     };canvas.restore()
    };canvas.scale(24/vector.viewportWidth,24/vector.viewportHeight);group(vector.root)
   }
  };canvas.restore()
 }
}
