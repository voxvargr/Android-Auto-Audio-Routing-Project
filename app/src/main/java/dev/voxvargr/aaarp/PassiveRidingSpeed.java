package dev.voxvargr.aaarp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;

/** Receives other clients' fixes, never asks GNSS for a new one. Main-thread confined. */
final class PassiveRidingSpeed implements LocationListener {
    static final long MAX_AGE_MS = 5000L;
    private final Context context;
    private final LocationManager manager;
    private Location latest;
    private boolean listening;

    PassiveRidingSpeed(Context context) {
        this.context = context.getApplicationContext();
        manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
    }

    @SuppressLint("MissingPermission")
    boolean start() {
        if (listening) return true;
        if (manager == null || !LocationWarmup.hasPreciseLocationPermission(context)) return false;
        try {
            // Fast passive delivery detects stops; callback work is tiny and adds no GPS demand.
            manager.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 1000L, 0f,
                    this, Looper.getMainLooper());
            listening = true;
            return true;
        } catch (RuntimeException error) {
            latest = null;
            return false;
        }
    }

    void stop() {
        if (listening && manager != null) {
            try { manager.removeUpdates(this); } catch (RuntimeException ignored) { }
        }
        listening = false;
        latest = null;
    }

    boolean isListening() { return listening; }

    float speedMps() {
        if (!listening || latest == null
                || !LocationWarmup.hasPreciseLocationPermission(context)) return Float.NaN;
        long age = SystemClock.elapsedRealtime() - latest.getElapsedRealtimeNanos() / 1000000L;
        if (age < 0L || age > MAX_AGE_MS || !latest.hasSpeed() || !latest.hasAccuracy()
                || !validAccuracy(latest.getAccuracy(), 40f)) return Float.NaN;
        if (Build.VERSION.SDK_INT >= 26
                && (!latest.hasSpeedAccuracy()
                || !validAccuracy(latest.getSpeedAccuracyMetersPerSecond(), 3f))) {
            return Float.NaN;
        }
        float speed = latest.getSpeed();
        return Float.isNaN(speed) || Float.isInfinite(speed) || speed < 0f || speed > 90f
                ? Float.NaN : speed;
    }

    private static boolean validAccuracy(float value, float maximum) {
        return !Float.isNaN(value) && !Float.isInfinite(value) && value >= 0f && value <= maximum;
    }

    @Override public void onLocationChanged(Location location) {
        latest = location == null ? null : new Location(location);
    }
    @Override public void onProviderDisabled(String provider) { latest = null; }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
}
