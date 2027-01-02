package com.alessio89g.mysearchwidget.data

import android.content.Context

/** Local editing state. Kept apart from widget settings and exported backups. */
internal data class SearchDraft(val text:String,val cursor:Int,val scroll:Float,val selectionEnd:Int=cursor) {
 companion object {
  private fun prefs(context:Context)=context.getSharedPreferences("search_drafts",Context.MODE_PRIVATE)

  fun load(context:Context,id:Int):SearchDraft? {
   val saved=prefs(context).all
   val text=(saved["text_$id"] as? String)?.takeIf {it.isNotEmpty()} ?: return null
   val cursor=(saved["cursor_$id"] as? Int ?: text.length).coerceIn(0,text.length)
   val selectionEnd=(saved["selection_end_$id"] as? Int ?: cursor).coerceIn(0,text.length)
   return SearchDraft(text,cursor,saved["scroll_$id"] as? Float ?: 0f,selectionEnd)
  }

  fun save(context:Context,id:Int,draft:SearchDraft?) {
   val editor=prefs(context).edit()
   if(draft==null || draft.text.isEmpty()) {
    editor.remove("text_$id").remove("cursor_$id").remove("scroll_$id").remove("selection_end_$id")
   } else {
    editor.putString("text_$id",draft.text).putInt("cursor_$id",draft.cursor).putFloat("scroll_$id",draft.scroll)
     .putInt("selection_end_$id",draft.selectionEnd)
   }
   editor.apply()
  }
 }
}
