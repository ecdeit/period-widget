# Shrinking is on for release builds. Compose and AndroidX ship consumer rules,
# so only project-specific keeps belong here.
#
# These classes are looked up by name, not by reference:
#   - Application and SQLiteOpenHelper subclass: named in the manifest / created
#     by the framework.
#   - WorkManager instantiates Worker subclasses reflectively.
#   - AppWidgetProvider receivers are resolved from the manifest at bind time.
-keep class com.example.periodwidget.PeriodWidgetApplication { *; }
-keep class com.example.periodwidget.WidgetUpdateWorker { *; }
-keepnames class * extends android.appwidget.AppWidgetProvider
-keepnames class * extends android.content.BroadcastReceiver

# Widget metadata lives in XML and is read through Resources, not through code.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
