package dev.mahim.marchix
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.documentfile.provider.DocumentFile

class MainActivity : Activity() {
 private val blue=Color.rgb(8,126,189); private val ink=Color.rgb(28,39,48)
 private val muted=Color.rgb(105,119,130); private val page=Color.rgb(245,248,250)
 private lateinit var content:LinearLayout
 private var rootFolder:DocumentFile?=null
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState)
  window.statusBarColor=page; window.navigationBarColor=page
  window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
  showHome()
 }
 private fun layout()=LinearLayout(this).apply{orientation=1;setBackgroundColor(page);setPadding(dp(20),dp(18),dp(20),dp(12))}
 private fun button(label:String,action:()->Unit)=Button(this).apply{
  text=label;isAllCaps=false;textSize=15f;setTextColor(Color.WHITE)
  backgroundTintList=android.content.res.ColorStateList.valueOf(blue);setOnClickListener{action()}
 }
 private fun showHome(){
  content=layout()
  content.addView(TextView(this).apply{text="MArchix";textSize=28f;setTextColor(ink);typeface=android.graphics.Typeface.DEFAULT_BOLD})
  content.addView(TextView(this).apply{text="Powerful inside. Clean outside.";textSize=14f;setTextColor(muted);setPadding(0,dp(5),0,dp(24))})
  content.addView(TextView(this).apply{text="STORAGE";textSize=12f;letterSpacing=.08f;setTextColor(muted);setPadding(0,0,0,dp(8))})
  content.addView(TextView(this).apply{text=if(rootFolder==null)"Storage access not set up" else "Storage folder connected";textSize=17f;setTextColor(ink);setPadding(0,0,0,dp(5))})
  content.addView(TextView(this).apply{text="Choose a folder once to browse files. Android controls which folders this app can access.";textSize=14f;setTextColor(muted);setPadding(0,0,0,dp(14))})
  content.addView(button(if(rootFolder==null)"Choose storage folder" else "Open files"){
   if(rootFolder==null)chooseFolder() else rootFolder?.let{openFolder(it)}
  },LinearLayout.LayoutParams(-1,dp(52)))
  content.addView(TextView(this).apply{text="QUICK ACCESS";textSize=12f;letterSpacing=.08f;setTextColor(muted);setPadding(0,dp(28),0,dp(10))})
  listOf("Images","Videos","Audio","Documents","Downloads").forEach{item->
   content.addView(TextView(this).apply{text=item;textSize=16f;setTextColor(ink);setPadding(dp(14),dp(14),dp(14),dp(14));setBackgroundColor(Color.WHITE)},
    LinearLayout.LayoutParams(-1,dp(52)).apply{bottomMargin=dp(7)})
  }
  setContentView(content)
 }
 private fun chooseFolder(){
  val i=Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply{addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)}
  startActivityForResult(i,41)
 }
 @Deprecated("Storage Access Framework callback")
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
  super.onActivityResult(requestCode,resultCode,data)
  if(requestCode==41&&resultCode==RESULT_OK){
   val uri=data?.data?:return
   val flags=data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
   contentResolver.takePersistableUriPermission(uri,flags)
   rootFolder=DocumentFile.fromTreeUri(this,uri);rootFolder?.let{openFolder(it)}
  }
 }
 private fun openFolder(folder:DocumentFile){
  content=layout()
  val top=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  top.addView(button("‹ Back"){showHome()},LinearLayout.LayoutParams(dp(100),dp(48)))
  top.addView(TextView(this).apply{text=folder.name?:"Files";textSize=20f;setTextColor(ink);setPadding(dp(12),0,0,0);maxLines=1})
  content.addView(top)
  val entries=folder.listFiles().sortedWith(compareByDescending<DocumentFile>{it.isDirectory}.thenBy{it.name?.lowercase()?:""})
  content.addView(TextView(this).apply{text=entries.size.toString()+" items";textSize=13f;setTextColor(muted);setPadding(0,dp(12),0,dp(12))})
  if(entries.isEmpty())content.addView(TextView(this).apply{text="This folder is empty";textSize=15f;setTextColor(muted);setPadding(0,dp(24),0,0)})
  entries.forEach{file->
   val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(8),dp(8),dp(8));setBackgroundColor(Color.WHITE)
    setOnClickListener{if(file.isDirectory)openFolder(file) else openFile(file)}}
   row.addView(TextView(this).apply{text=(if(file.isDirectory)"▰  " else "▤  ")+(file.name?:"Unnamed");textSize=15f;setTextColor(ink);maxLines=2},LinearLayout.LayoutParams(0,-2,1f))
   row.addView(TextView(this).apply{text=if(file.isDirectory)"Folder" else sizeText(file.length());textSize=12f;setTextColor(muted)})
   content.addView(row,LinearLayout.LayoutParams(-1,dp(58)).apply{bottomMargin=dp(5)})
  }
  content.addView(button("＋  New folder"){createFolder(folder)},LinearLayout.LayoutParams(-1,dp(50)).apply{topMargin=dp(12)})
  setContentView(content)
 }
 private fun createFolder(folder:DocumentFile){
  val input=EditText(this).apply{hint="Folder name"}
  android.app.AlertDialog.Builder(this).setTitle("Create folder").setView(input).setNegativeButton("Cancel",null)
   .setPositiveButton("Create"){_,_->val n=input.text.toString().trim()
    if(n.isNotEmpty()){if(folder.createDirectory(n)!=null)openFolder(folder) else Toast.makeText(this,"Could not create folder",Toast.LENGTH_SHORT).show()}
   }.show()
 }
 private fun openFile(file:DocumentFile){
  try{startActivity(Intent(Intent.ACTION_VIEW).apply{setDataAndType(file.uri,contentResolver.getType(file.uri)?:"*/*");addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)})}
  catch(_:Exception){Toast.makeText(this,"No app can open this file",Toast.LENGTH_SHORT).show()}
 }
 private fun sizeText(n:Long):String=when{n<1024->"$n B";n<1048576->(n/1024).toString()+" KB";else->String.format("%.1f MB",n/1048576f)}
 private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
}