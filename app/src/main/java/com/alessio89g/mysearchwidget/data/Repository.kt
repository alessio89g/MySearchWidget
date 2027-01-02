package com.alessio89g.mysearchwidget.data

import com.alessio89g.mysearchwidget.R
import com.alessio89g.mysearchwidget.i18n.*
import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import java.util.UUID

private val Context.store by preferencesDataStore("my_search_widget")
class Repository(private val context: Context) {
 private val enginesKey=stringPreferencesKey("engines")
 private val hiddenKey=stringSetPreferencesKey("hidden_widgets")
 private val modelsKey=stringPreferencesKey("templates")
 private fun initial(id:Int):WidgetConfig {
  val preset=DefaultWidget.create(context)
  val options=android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetOptions(id)
  return if(com.alessio89g.mysearchwidget.widget.WidgetViewport.hasAllocation(options))preset.initialWidth(com.alessio89g.mysearchwidget.widget.WidgetViewport.from(context,options).width) else preset
 }
 suspend fun config(id: Int): WidgetConfig {
  val raw=context.store.data.first()[stringPreferencesKey("widget_$id")] ?: return initial(id)
  return Catalog.json.decodeFromString(raw)
 }
 // One-time migration captures the current composition without creating unsaved slots.
 suspend fun anchorWidth(id:Int,width:Int):WidgetConfig {
  var result=DefaultWidget.create(context).initialWidth(width)
  context.store.edit {p->
   val key=stringPreferencesKey("widget_$id")
   p[key]?.let {raw->
    val current=Catalog.json.decodeFromString<WidgetConfig>(raw)
    result=if(current.referenceWidthDp==null)current.copy(referenceWidthDp=width) else current
    if(result!=current)p[key]=Catalog.json.encodeToString(result)
   }
  }
  return result
 }
 // Only committed configurations belong in the library. A launcher may bind
 // preview or abandoned IDs; missing data must not manufacture default entries.
 suspend fun library(boundIds:Set<Int>):Map<Int,WidgetConfig> {
  val p=context.store.data.first();val hidden=p[hiddenKey].orEmpty()
  return boundIds.filter {it.toString() !in hidden}.mapNotNull {id->
   p[stringPreferencesKey("widget_$id")]?.let {id to Catalog.json.decodeFromString<WidgetConfig>(it)}
  }.toMap()
 }
 suspend fun confirmPinned(id:Int) {
  require(id>0)
  context.store.edit {p->
   val key=stringPreferencesKey("widget_$id")
   if(!p.contains(key))p[key]=Catalog.json.encodeToString(initial(id))
  }
 }
 suspend fun hasConfig(id:Int)=context.store.data.first().contains(stringPreferencesKey("widget_$id"))
 suspend fun removeLibraryItems(widgetIds:Set<Int>,templateIds:Set<String>) {context.store.edit {p->
  // Providers cannot delete IDs owned by a different AppWidgetHost. Keep active
  // settings intact and hide the library entry until explicitly configured again.
  p[hiddenKey]=p[hiddenKey].orEmpty()+widgetIds.map {it.toString()}
  val old=p[modelsKey]?.let {Catalog.json.decodeFromString<List<Template>>(it)} ?: emptyList()
  p[modelsKey]=Catalog.json.encodeToString(old.filterNot {it.id in templateIds})
 }}
 suspend fun save(id: Int,c: WidgetConfig) {
  require(id>0);Validation.config(c)
  context.store.edit { it[stringPreferencesKey("widget_$id")]=Catalog.json.encodeToString(c);it[hiddenKey]=it[hiddenKey].orEmpty()-id.toString() }
 }
 suspend fun remove(id: Int) {
  SearchDraft.save(context,id,null)
  context.store.edit { it.remove(stringPreferencesKey("widget_$id"));it[hiddenKey]=it[hiddenKey].orEmpty()-id.toString() }
 }
 suspend fun engines(): List<Engine> = Catalog.engines + customEngines()
 private suspend fun customEngines(): List<Engine> = context.store.data.first()[enginesKey]?.let { Catalog.json.decodeFromString(it) } ?: emptyList()
 suspend fun engine(id: String): Engine = engines().firstOrNull { it.id==id } ?: Catalog.engines.first()
 suspend fun saveEngine(e: Engine) {
  Validation.engine(e);require(Catalog.engines.none { it.id==e.id })
  context.store.edit { p ->
   val old=p[enginesKey]?.let { Catalog.json.decodeFromString<List<Engine>>(it) } ?: emptyList()
   p[enginesKey]=Catalog.json.encodeToString(old.filterNot { it.id==e.id }+e)
  }
 }
 suspend fun deleteEngine(id: String) {
  context.store.edit { p ->
   require(p.asMap().filterKeys { it.name.startsWith("widget_") }.values.none { Catalog.json.decodeFromString<WidgetConfig>(it as String).let {c->c.engineId==id || ModeSettings.resolve(c,true).engineId==id} }) { tr(R.string.engine_in_use) }
   val old=p[enginesKey]?.let { Catalog.json.decodeFromString<List<Engine>>(it) } ?: emptyList()
   p[enginesKey]=Catalog.json.encodeToString(old.filterNot { it.id==id })
  }
 }
 suspend fun templates(): List<Template> = context.store.data.first()[modelsKey]?.let { Catalog.json.decodeFromString(it) } ?: emptyList()
 // Import only appends to the model library. It never writes widget_* or engines.
 suspend fun importBackup(raw: String): Template {
  val backup=Validation.parse(raw)
  Assets.validate(context, backup.config.assets)
  val model=Template(UUID.randomUUID().toString(),tr(R.string.template_name,java.text.SimpleDateFormat("dd/MM HH:mm",java.util.Locale.forLanguageTag(AppLanguage.code)).format(java.util.Date())),backup)
  context.store.edit { p ->
   val old=p[modelsKey]?.let { Catalog.json.decodeFromString<List<Template>>(it) } ?: emptyList()
   p[modelsKey]=Catalog.json.encodeToString(old+model)
  }
  return model
 }
 suspend fun deleteTemplate(id: String) { context.store.edit { p ->
  val old=p[modelsKey]?.let { Catalog.json.decodeFromString<List<Template>>(it) } ?: emptyList()
  p[modelsKey]=Catalog.json.encodeToString(old.filterNot { it.id==id })
 } }
 // Called only after the separate Apply confirmation. Resolve ID conflicts without changing other widgets.
 suspend fun prepareTemplate(t: Template): WidgetConfig {
  var config=t.backup.config
  for(e in listOf(t.backup.engine)+t.backup.additionalEngines) {
   val same=engines().firstOrNull {it.id==e.id}
   if(same==e)continue
   val newEngine=if(same==null)e else e.copy(id=UUID.randomUUID().toString())
   saveEngine(newEngine)
   if(config.engineId==e.id)config=config.copy(engineId=newEngine.id)
   if(config.modes.dark["engineId"]==kotlinx.serialization.json.JsonPrimitive(e.id))config=config.copy(modes=config.modes.copy(dark=config.modes.dark+("engineId" to kotlinx.serialization.json.JsonPrimitive(newEngine.id))))
  }
  return config
 }
}
