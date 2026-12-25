import sys,re
J=sys.argv[1]+"/app/src/main/java/com/fergusonconsultancy/cielo/"
p=J+"MainActivity.kt"; s=open(p).read()
s=s.replace("            sheet?.place(wide, edges)\n","            android.util.Log.i(\"ABINS\", \"$bars ime ${insets.getInsets(WindowInsets.Type.ime()).bottom}\"); sheet?.place(wide, edges)\n",1); open(p,"w").write(s)
p=J+"Sheets.kt"; s=open(p).read()
s=s.replace("        if (width == 0) return@with\n","        if (width == 0) return@with\n        android.util.Log.i(\"ABSET\", \"$wide $width $height $edges\")\n",1); open(p,"w").write(s)
p=J+"SkyView.kt"; s=open(p).read()
s=s.replace("    fun refreshData() {\n","    fun refreshData() {\n        android.util.Log.i(\"ABREF\", Throwable().stackTrace[1].toString())\n",1); open(p,"w").write(s)
