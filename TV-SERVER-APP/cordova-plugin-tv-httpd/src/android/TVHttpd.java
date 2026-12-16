package com.local.tvserver;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import org.apache.cordova.CordovaPlugin;

public class TVHttpd extends CordovaPlugin {

    @Override
    public void pluginInitialize() {
        try {
            Context context = this.cordova.getActivity().getApplicationContext();
            Intent i = new Intent(context, TVHttpService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i);
            } else {
                context.startService(i);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}