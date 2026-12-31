package com.mgshd.recomp;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.widget.RemoteViews;

/**
 * An icon with the game's art for the home screen. It is a widget, because Android puts the app's own
 * icon on the corner of every shortcut that an app makes.
 */
public final class IconWidget extends AppWidgetProvider {
  /** The usual size of an icon, and of the label under it, in dp. */
  private static final int ICON = 60, LABEL = 22;

  @Override
  public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
    Bitmap icon = Art.roundIcon(context);
    for (int id : ids) {
      manager.updateAppWidget(id, views(context, icon, manager.getAppWidgetOptions(id)));
    }
  }

  @Override
  public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
    manager.updateAppWidget(id, views(context, Art.roundIcon(context), options));
  }

  private static int id(Context context, String type, String name) {
    return context.getResources().getIdentifier(name, type, context.getPackageName());
  }

  private static RemoteViews views(Context context, Bitmap icon, Bundle options) {
    RemoteViews views = new RemoteViews(context.getPackageName(), id(context, "layout", "icon_widget"));
    int picture = id(context, "id", "icon_picture");
    if (icon != null) {
      views.setImageViewBitmap(picture, icon);
    }
    // As large as the icons around it in one cell, and larger if the player makes it larger.
    int height = options == null ? 0 : options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT);
    int spare = height > 0 && height < 150 ? Math.max(0, height - LABEL - ICON) : 0;
    views.setViewPadding(picture, 0, Look.dp(context, spare / 2f), 0, 0);
    views.setViewPadding(id(context, "id", "icon_label"), 0, Look.dp(context, 4), 0,
        Look.dp(context, spare / 2f));
    views.setTextViewText(id(context, "id", "icon_label"), Game.of(context).title);
    views.setOnClickPendingIntent(id(context, "id", "icon_widget"), PendingIntent.getActivity(context, 0,
        new Intent(context, LauncherActivity.class).setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
    return views;
  }

  /** Gives the icons that are on the home screen the current picture. */
  static void update(Context context) {
    AppWidgetManager manager = AppWidgetManager.getInstance(context);
    if (manager == null) {
      return;
    }
    int[] ids = manager.getAppWidgetIds(new ComponentName(context, IconWidget.class));
    if (ids.length > 0) {
      new IconWidget().onUpdate(context, manager, ids);
    }
  }

  static boolean isSupported(Context context) {
    AppWidgetManager manager = AppWidgetManager.getInstance(context);
    return manager != null && manager.isRequestPinAppWidgetSupported();
  }

  /** Asks the player, in Android's own window, to put the icon on the home screen. */
  static boolean add(Context context) {
    Bundle extras = new Bundle();
    extras.putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, views(context, Art.roundIcon(context), null));
    return isSupported(context) && AppWidgetManager.getInstance(context)
        .requestPinAppWidget(new ComponentName(context, IconWidget.class), extras, null);
  }
}
