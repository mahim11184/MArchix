package dev.mahim.marchix

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.*
import java.util.Locale

class StorageCleanerScreen(private val context:Context,private val onBack:()->Unit) {
    private val blue=Color.rgb(53,133,205); private val ink=Color.rgb(28,48,72); private val muted=Color.rgb(103,125,150)
    private val scanner=JunkScanner(context); private val checked=linkedSetOf<String>(); private val rows=linkedMapOf<String,JunkScanner.Finding>()
    private lateinit var list:LinearLayout; private lateinit var status:TextView; private lateinit var summary:TextView
    fun createView():View {
        val root=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(Color.rgb(244,248,253))}
        val head=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;setPadding(18,16,18,16);background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(Color.rgb(68,148,211),Color.rgb(119,187,226)))}
        val bar=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
        bar.addView(TextView(context).apply{text="‹";textSize=30f;setTextColor(Color.WHITE);setOnClickListener{scanner.cancel();onBack()}},LinearLayout.LayoutParams(48,-2))
        bar.addView(TextView(context).apply{text="Storage Cleaner";textSize=22f;setTextColor(Color.WHITE);setTypeface(null,1)})
        head.addView(bar)
        summary=TextView(context).apply{setTextColor(Color.WHITE);textSize=13f;setPadding(0,10,0,0)};head.addView(summary);root.addView(head)
        status=TextView(context).apply{setTextColor(ink);textSize=13f;setPadding(16,12,16,6)};root.addView(status)
        val actions=LinearLayout(context).apply{gravity=Gravity.CENTER}
        fun action(label:String,fn:()->Unit){actions.addView(TextView(context).apply{text=label;textSize=13f;setTextColor(blue);gravity=Gravity.CENTER;setPadding(8,12,8,12);setOnClickListener{fn()}},LinearLayout.LayoutParams(0,-2,1f))}
        action("Scan") { scan() }; action("App analyzer") { apps() }; action("Delete selected") { delete() }
        root.addView(actions)
        list=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;setPadding(12,4,12,16)}
        root.addView(ScrollView(context).apply{addView(list)},LinearLayout.LayoutParams(-1,0,1f))
        refreshSummary();scan();return root
    }
    private fun refreshSummary(){try{val s=scanner.summary();summary.text="Used "+size(s.third)+" / "+size(s.first)+"  •  Free "+size(s.second)}catch(_:Exception){summary.text="Storage information unavailable"}}
    private fun scan(){
        checked.clear();rows.clear();list.removeAllViews();status.text="Scanning shared storage…"
        scanner.scan(progress={path,count->(context as? android.app.Activity)?.runOnUiThread{status.text="Scanned "+count+" files • "+path.takeLast(38)}}){r->
            (context as? android.app.Activity)?.runOnUiThread{
                status.text="Scan complete • "+r.scanned+" files • "+r.skipped+" inaccessible"
                r.findings.forEach{f->rows[f.file.absolutePath]=f}
                render(r.findings)
            }
        }
    }
    private fun render(items:List<JunkScanner.Finding>){
        list.removeAllViews()
        items.groupBy{it.kind}.forEach{(kind,group)->
            list.addView(TextView(context).apply{text=kind.name.replace('_',' ')+" • "+group.size;textSize=14f;setTextColor(blue);setTypeface(null,1);setPadding(8,12,8,5)})
            group.forEach{f->
                val line=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(6,6,6,6);setBackgroundColor(Color.WHITE)}
                line.addView(CheckBox(context).apply{isChecked=checked.contains(f.file.absolutePath);setOnCheckedChangeListener{_,v->if(v)checked.add(f.file.absolutePath)else checked.remove(f.file.absolutePath)}})
                val info=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL}
                info.addView(TextView(context).apply{text=f.file.name;textSize=14f;setTextColor(ink);maxLines=1})
                info.addView(TextView(context).apply{text=f.detail+" • "+size(f.bytes);textSize=11f;setTextColor(muted);maxLines=1})
                line.addView(info,LinearLayout.LayoutParams(0,-2,1f));list.addView(line,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=5})
            }
        }
        if(items.isEmpty())list.addView(TextView(context).apply{text="No cleanup candidates found.";setTextColor(muted);setPadding(12,24,12,24)})
    }
    private fun delete(){
        if(checked.isEmpty()){Toast.makeText(context,"Select items first",Toast.LENGTH_SHORT).show();return}
        AlertDialog.Builder(context).setTitle("Delete "+checked.size+" selected items?").setMessage("This permanently deletes the checked files and folders. Review before continuing.")
            .setNegativeButton("Cancel",null).setPositiveButton("Delete"){_,_->
                var bytes=0L;var count=0
                checked.toList().forEach{key->val f=rows[key]?:return@forEach;if(scanner.delete(f)){bytes+=f.bytes;count++}}
                checked.clear();Toast.makeText(context,"Deleted "+count+" • "+size(bytes)+" reported freed",Toast.LENGTH_LONG).show();refreshSummary();scan()
            }.show()
    }
    private fun apps(){
        val a=AppStorageAnalyzer(context)
        if(!a.hasUsageAccess()){AlertDialog.Builder(context).setTitle("Usage access required").setMessage("Android requires Usage access to read per-app data and cache sizes. Without it, exact cache sizes are unavailable.")
            .setNegativeButton("Cancel",null).setPositiveButton("Open settings"){_,_->context.startActivity(a.usageAccessIntent())}.show();return}
        status.text="Reading installed app storage…"
        a.scan(true,{_,_->}){apps->(context as? android.app.Activity)?.runOnUiThread{showApps(apps)}}
    }
    private fun showApps(apps:List<AppStorageAnalyzer.AppSize>){
        val sorted=apps.sortedByDescending{it.totalBytes}
        val labels=sorted.map{it.label+" • "+size(it.totalBytes)+"\nAPK "+size(it.apkBytes)+" • Data "+size(it.dataBytes)+" • Cache "+size(it.cacheBytes)}.toTypedArray()
        val listView=ListView(context);listView.adapter=ArrayAdapter(context,android.R.layout.simple_list_item_1,labels)
        listView.setOnItemClickListener{_,_,i,_->val app=sorted[i];AlertDialog.Builder(context).setTitle(app.label).setMessage("APK: "+size(app.apkBytes)+"\nData: "+size(app.dataBytes)+"\nCache: "+size(app.cacheBytes)+"\n\nAndroid does not let ordinary apps silently clear another app's cache.")
            .setPositiveButton("App settings"){_,_->context.startActivity(AppStorageAnalyzer(context).appSettingsIntent(app.app.packageName))}.setNegativeButton("Close",null).show()}
        AlertDialog.Builder(context).setTitle("Big Apps • tap an app to manage cache").setView(listView).setNegativeButton("Close",null).show()
    }
    private fun size(n:Long):String=when{n<1024->n.toString()+" B";n<1048576->String.format(Locale.US,"%.1f KB",n/1024f);n<1073741824->String.format(Locale.US,"%.1f MB",n/1048576f);else->String.format(Locale.US,"%.2f GB",n/1073741824f)}
}
