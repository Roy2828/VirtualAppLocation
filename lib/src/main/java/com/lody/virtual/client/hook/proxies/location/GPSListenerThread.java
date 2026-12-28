package com.lody.virtual.client.hook.proxies.location;

import android.location.Location;
import android.os.Build.VERSION;
import android.os.Handler;
import android.os.Looper;

import com.lody.virtual.client.ipc.VirtualLocationManager;
import com.lody.virtual.remote.vloc.VLocation;

import java.util.Map;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.ConcurrentHashMap;

import mirror.android.location.LocationManager;


public class GPSListenerThread extends TimerTask {
    private static GPSListenerThread INSTANCE;
    private Handler handler = new Handler(Looper.getMainLooper());
    private boolean isRunning = false;
    private ConcurrentHashMap<Object, Long> listeners = new ConcurrentHashMap<>();
    private Timer timer = new Timer();

    static {
        INSTANCE = new GPSListenerThread();
    }

    private void notifyGPSStatus(Map listeners) {
        if (listeners != null && !listeners.isEmpty()) {
            //noinspection unchecked
            Set<Map.Entry> entries = listeners.entrySet();
            for (Map.Entry entry : entries) {
                try {
                    Object value = entry.getValue();
                    if (value != null) {
                        MockLocationHelper.invokeSvStatusChanged(value);
                    }
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
        }
    }

    private void notifyLocation(Map listeners) {
        if (listeners != null) {
            try {
                if (!listeners.isEmpty()) {
                    VLocation vLocation = VirtualLocationManager.get().getLocation();
                    if (vLocation != null && !vLocation.isEmpty()) {
                        Location location = vLocation.toSysLocation();
                        //noinspection unchecked
                        Set<Map.Entry> entries = listeners.entrySet();
                        for (Map.Entry entry : entries) {
                            Object value = entry.getValue();
                            if (value != null) {
                                try {
                                    LocationManager.ListenerTransport.onLocationChanged.call(value, location);
                                } catch (Throwable e) {
                                    e.printStackTrace();
                                }
                            }
                        }
                    }
                }
            } catch (Throwable e) {
                e.printStackTrace();
            }
        }
    }

    private void notifyMNmeaListener(Map listeners) {
        if (listeners != null && !listeners.isEmpty()) {
            //noinspection unchecked
            Set<Map.Entry> entries = listeners.entrySet();
            for (Map.Entry entry : entries) {
                try {
                    Object value = entry.getValue();
                    if (value != null) {
                        MockLocationHelper.invokeNmeaReceived(value);
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
    }

    public void addListenerTransport(Object transport) {
        if (transport == null) {
            return;
        }
        this.listeners.put(transport, System.currentTimeMillis());
        if (!isRunning) {
            synchronized (this) {
                if (!isRunning) {
                    isRunning = true;
                    timer.schedule(this, 200, 1000);
                }
            }
        } else {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (LocationManager.mListeners != null) {
                        notifyLocation(LocationManager.mListeners.get(transport));
                    }
                }
            }, 200);
        }
    }

    public void removeListenerTransport(Object transport) {
        if (transport != null) {
            listeners.remove(transport);
        }
    }

    public void run() {
        if (!listeners.isEmpty()) {
            if (VirtualLocationManager.get().getMode() == VirtualLocationManager.MODE_CLOSE) {
                listeners.clear();
                return;
            }
            for (Map.Entry entry : this.listeners.entrySet()) {
                try {
                    Object transport = entry.getKey();
                    Map gpsStatusListeners = null;
                    if (VERSION.SDK_INT >= 24) {
                        if (LocationManager.mGnssStatusListeners != null) {
                            notifyGPSStatus(LocationManager.mGnssStatusListeners.get(transport));
                        }
                        if (LocationManager.mGnssNmeaListeners != null) {
                            notifyMNmeaListener(LocationManager.mGnssNmeaListeners.get(transport));
                        }
                        if (LocationManager.mGpsStatusListeners != null) {
                            gpsStatusListeners = LocationManager.mGpsStatusListeners.get(transport);
                            notifyGPSStatus(gpsStatusListeners);
                        }
                        if (LocationManager.mGpsNmeaListeners != null) {
                            notifyMNmeaListener(LocationManager.mGpsNmeaListeners.get(transport));
                        }
                    } else {
                        if (LocationManager.mGpsStatusListeners != null) {
                            gpsStatusListeners = LocationManager.mGpsStatusListeners.get(transport);
                            notifyGPSStatus(gpsStatusListeners);
                        }
                        if (LocationManager.mNmeaListeners != null) {
                            notifyMNmeaListener(LocationManager.mNmeaListeners.get(transport));
                        }
                    }
                    final Map mListeners = LocationManager.mListeners != null ? LocationManager.mListeners.get(transport) : null;
                    if (mListeners != null && !mListeners.isEmpty()) {
                        notifyLocation(mListeners);
                    } else if (gpsStatusListeners != null && !gpsStatusListeners.isEmpty()) {
                        handler.postDelayed(new Runnable() {
                            public void run() {
                                Map delayed = LocationManager.mListeners != null ? LocationManager.mListeners.get(transport) : null;
                                GPSListenerThread.this.notifyLocation(delayed);
                            }
                        }, 100);
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
    }

    public void stop() {
        this.timer.cancel();
    }

    public static GPSListenerThread get() {
        return INSTANCE;
    }

    private GPSListenerThread() {
    }
}