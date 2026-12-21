package com.currencywidget

import android.app.*
import android.appwidget.*
import android.content.*
import android.os.Bundle
import android.widget.*
import android.text.InputType
import androidx.work.*
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.util.concurrent.TimeUnit
import java.text.NumberFormat
import java.util.Currency
import java.util.Date

object Store {
 fun prefs(c: Context) = c.getSharedPreferences("currency", Context.MODE_PRIVATE)
 fun key(id:Int,k:String) = "$id:$k"
 fun get(c:Context,id:Int,k:String,d:String) = prefs(c).getString(key(id,k),d) ?: d
 fun put(c:Context,id:Int,k:String,v:String) { prefs(c).edit().putString(key(id,k),v).apply() }
 fun rates(c:Context) = JSONObject(prefs(c).getString("rates","{}") ?: "{}")
 fun rate(c:Context,a:String,b:String):Double? { if(a==b)return 1.0; val r=rates(c); val x=r.optDouble(a); val y=r.optDouble(b); return if(x.isFinite() && y.isFinite() && x>0 && y>0)y/x else null }
 fun format(v:Double, digits:Int=2) = NumberFormat.getNumberInstance().apply { maximumFractionDigits=digits; minimumFractionDigits=if(digits==2) 2 else 0 }.format(v)
 fun updatedLabel(t:Long):String { val date=java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()); val today=java.time.LocalDate.now(); val day=when(date.toLocalDate()){today -> "today"; today.minusDays(1) -> "yesterday"; else -> date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))}; return "Updated $day, "+date.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a")) }
 fun schedule(c:Context) { val w=WorkManager.getInstance(c); val constraints=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(); w.enqueueUniquePeriodicWork("daily-rates",ExistingPeriodicWorkPolicy.KEEP,PeriodicWorkRequestBuilder<Refresh>(24,TimeUnit.HOURS).setConstraints(constraints).setInitialDelay(24,TimeUnit.HOURS).build()); if(System.currentTimeMillis()-prefs(c).getLong("updated",0)>=86400000L) refresh(c) }
 fun refresh(c:Context) { WorkManager.getInstance(c).enqueueUniqueWork("fetch-rates",ExistingWorkPolicy.KEEP,OneTimeWorkRequestBuilder<Refresh>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()) }
}
class Refresh(c:Context,p:WorkerParameters):Worker(c,p) {
 override fun doWork():Result { return try {
  val conn=URL("https://open.er-api.com/v6/latest/USD").openConnection() as HttpsURLConnection
  conn.connectTimeout=15000; conn.readTimeout=15000
  val json=try { conn.inputStream.bufferedReader().use { JSONObject(it.readText()) } } finally { conn.disconnect() }
  check(json.getString("result")=="success"); val rates=json.getJSONObject("rates"); check(rates.optDouble("USD")==1.0 && rates.optDouble("INR")>0)
  Store.prefs(applicationContext).edit().putString("rates",rates.toString()).putLong("updated",System.currentTimeMillis()).putLong("sourceTime",json.optLong("time_last_update_unix")*1000).commit()
  CurrencyWidget.renderAll(applicationContext); Result.success()
 } catch(e:Exception) { CurrencyWidget.renderAll(applicationContext); Result.retry() } }
}
class CurrencyWidget:AppWidgetProvider() {
 override fun onUpdate(c:Context,m:AppWidgetManager,ids:IntArray) { Store.schedule(c); ids.forEach { render(c,it) } }
 override fun onAppWidgetOptionsChanged(c:Context,m:AppWidgetManager,id:Int,options:Bundle) { render(c,id) }
 override fun onReceive(c:Context,i:Intent) { super.onReceive(c,i); val id=i.getIntExtra("id",-1); when(i.action) { "currency.refresh" -> Store.refresh(c); "currency.swap" -> { val a=Store.get(c,id,"from","MYR"); val b=Store.get(c,id,"to","INR"); Store.put(c,id,"from",b); Store.put(c,id,"to",a); val side=Store.get(c,id,"side","a"); Store.put(c,id,"side",if(side=="a")"b" else "a"); render(c,id) } } }
 companion object {
 fun renderAll(c:Context) { AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c,CurrencyWidget::class.java)).forEach { render(c,it) } }
 fun render(c:Context,id:Int) { val a=Store.get(c,id,"from","MYR"); val b=Store.get(c,id,"to","INR"); val n=Store.get(c,id,"amount","100").toDoubleOrNull()?:0.0; val side=Store.get(c,id,"side","a"); val r=Store.rate(c,a,b); val v=RemoteViews(c.packageName,R.layout.widget)
 v.setTextViewText(R.id.from,"$a ▾"); v.setTextViewText(R.id.to,"$b ▾"); v.setTextViewText(R.id.a,if(side=="a")Store.format(n) else r?.let{Store.format(n/it)}?:"—"); v.setTextViewText(R.id.b,if(side=="b")Store.format(n) else r?.let{Store.format(n*it)}?:"—"); v.setTextViewText(R.id.rate,r?.let{"1 $a = ${Store.format(it,4)} $b"}?:"Rates unavailable")
 val t=Store.prefs(c).getLong("updated",0); val source=Store.prefs(c).getLong("sourceTime",0); v.setTextViewText(R.id.updated,if(t==0L)"Waiting for rates" else Store.updatedLabel(if(source>0)source else t) + if(System.currentTimeMillis()-t>86400000L)" • cached" else "")
 listOf(R.id.a to "a",R.id.b to "b",R.id.from to "from",R.id.to to "to").forEach { (view,mode) -> val i=Intent(c,Editor::class.java).setAction("currency.edit.$id.$mode").putExtra("id",id).putExtra("mode",mode); v.setOnClickPendingIntent(view,PendingIntent.getActivity(c,0,i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)) }
 listOf(R.id.refresh to "currency.refresh",R.id.swap to "currency.swap").forEach { (view,action)-> val i=Intent(c,CurrencyWidget::class.java).setAction(action).setData(android.net.Uri.parse("currency://widget/$id/$action")).putExtra("id",id); v.setOnClickPendingIntent(view,PendingIntent.getBroadcast(c,0,i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)) }; AppWidgetManager.getInstance(c).updateAppWidget(id,v) }
 }
}
class Editor:Activity() {
 override fun onCreate(state:Bundle?) { super.onCreate(state); Store.schedule(this); val id=intent.getIntExtra("id",-1); val mode=intent.getStringExtra("mode")?:""; if(id<0) { AlertDialog.Builder(this).setTitle("Currency Widget").setMessage("Long-press your home screen, select Widgets, then add Currency Widget. Tap either amount to edit or either currency to change it. Rates refresh daily.\n\nRates by open.er-api.com").setPositiveButton("OK"){_,_->finish()}.setOnCancelListener{finish()}.show(); return }
 if(mode=="from"||mode=="to") { val codes=(Store.rates(this).keys().asSequence().toList().ifEmpty { Currency.getAvailableCurrencies().map{it.currencyCode} }).sorted(); val search=EditText(this).apply{hint="Search currency";setSingleLine()}; val list=ListView(this); val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;addView(search);addView(list,LinearLayout.LayoutParams(-1,0,1f))}; val dialog=AlertDialog.Builder(this).setTitle("Select currency").setView(box).setNegativeButton("Cancel"){_,_->finish()}.create()
 fun label(code:String)=code+" — "+runCatching{Currency.getInstance(code).displayName}.getOrDefault(code)
 var filtered=codes
 fun update(q:String){filtered=codes.filter{label(it).contains(q,true)};list.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,filtered.map{label(it)})}
 update(""); search.addTextChangedListener(object:android.text.TextWatcher{override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){};override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){update(s.toString())};override fun afterTextChanged(s:android.text.Editable?){} }); list.setOnItemClickListener{_,_,pos,_->Store.put(this,id,mode,filtered[pos]);CurrencyWidget.render(this,id);dialog.dismiss();finish()};dialog.setOnCancelListener{finish()};dialog.show();dialog.window?.setLayout(-1,(resources.displayMetrics.heightPixels*0.65).toInt()); return }
 val a=Store.get(this,id,"from","MYR");val b=Store.get(this,id,"to","INR");val n=Store.get(this,id,"amount","100").toDoubleOrNull()?:0.0;val side=Store.get(this,id,"side","a");val r=Store.rate(this,a,b);val initial=if(side==mode)n else if(mode=="a")r?.let{n/it} else r?.let{n*it};val input=EditText(this).apply{inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL;setText(initial?.let{java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString()}?:"");selectAll()};val d=AlertDialog.Builder(this).setTitle("Amount in ${if(mode=="a")a else b}").setView(input).setNegativeButton("Cancel"){_,_->finish()}.setPositiveButton("Done",null).create();d.setOnCancelListener{finish()};d.show();d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{val value=input.text.toString().toDoubleOrNull();if(value==null||!value.isFinite()||value<0||value>1e15){input.error="Enter a valid amount"}else{Store.put(this,id,"amount",value.toString());Store.put(this,id,"side",mode);CurrencyWidget.render(this,id);d.dismiss();finish()}};input.requestFocus();d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
 }
}
