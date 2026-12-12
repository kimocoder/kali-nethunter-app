package com.offsec.nethunter.gps;

import android.Manifest;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresPermission;
import androidx.core.location.GnssStatusCompat;
import androidx.core.location.LocationManagerCompat;

import java.util.ArrayList;
import java.util.List;

public final class NMEA {
    private static GnssStatusCompat lastGnssStatus;

    // Call this once to register for GNSS updates. The compat callback bridges
    // GpsStatus on API 21-23, so one GnssStatus shape covers every API level.
    @RequiresPermission(Manifest.permission.ACCESS_FINE_LOCATION)
    public static void registerGnssStatusCallback(LocationManager locationManager) {
        LocationManagerCompat.registerGnssStatusCallback(locationManager,
                new GnssStatusCompat.Callback() {
                    @Override
                    public void onSatelliteStatusChanged(@NonNull GnssStatusCompat status) {
                        lastGnssStatus = status;
                    }
                }, new Handler(Looper.getMainLooper()));
    }

    public static String formatSpeedKt(Location location) {
        return location.hasSpeed() ? String.valueOf(location.getSpeed() * 1.94384449) : "";
    }

    /**
     * Formats the bearing from the #Location into a string.  If the
     * bearing is unknown, it returns an empty string.
     */
    public static String formatBearing(Location location) {
        return location.hasBearing() ? String.valueOf(location.getBearing()) : "";
    }

    public static String formatGpsGsa() {
        if (lastGnssStatus == null) return "";
        StringBuilder prn = new StringBuilder();
        int nbr_sat = 0;
        int satCount = lastGnssStatus.getSatelliteCount();
        for (int i = 0; i < 12; i++) {
            if (i < satCount && lastGnssStatus.usedInFix(i)) {
                prn.append(lastGnssStatus.getSvid(i));
                nbr_sat++;
            }
            prn.append(",");
        }
        String fix = (nbr_sat > 3) ? "3" : (nbr_sat > 0) ? "2" : "1";
        return fix + "," + prn + ",,,";
    }

    public static List<String> formatGpsGsv() {
        List<String> gsv = new ArrayList<>();
        if (lastGnssStatus == null) return gsv;
        int nbr_sat = lastGnssStatus.getSatelliteCount();
        int idx = 0;
        for (int i = 0; i < 3 && idx < nbr_sat; i++) {
            StringBuilder g = new StringBuilder(Integer.toString(nbr_sat));
            for (int n = 0; n < 4 && idx < nbr_sat; n++, idx++) {
                g.append(",").append(lastGnssStatus.getSvid(idx))
                        .append(",").append(lastGnssStatus.getElevationDegrees(idx))
                        .append(",").append(lastGnssStatus.getAzimuthDegrees(idx))
                        .append(",").append(lastGnssStatus.getCn0DbHz(idx));
            }
            gsv.add(g.toString());
        }
        return gsv;
    }
}
