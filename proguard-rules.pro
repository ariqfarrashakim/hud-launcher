# Pertahankan method reflection StatusBarManager & ViewHolder RecyclerView
-keepclassmembers class * {
    public void expandNotificationsPanel();
}
-keepclassmembers class com.minimal.hudlauncher.AppAdapter$AppViewHolder {
    <init>(android.view.View);
}
