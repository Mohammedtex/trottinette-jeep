package ma.mouhcine.trottinette;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Application de contrôle Bluetooth pour trottinettes Jeep 2xe Adventurer / Urban Camou.
 * Protocole repris de l'application officielle Jeep e-mobility (contrôleur "MadAir").
 */
@SuppressLint("MissingPermission")
public class MainActivity extends Activity {

    static final UUID SVC = UUID.fromString("b2368520-2ee3-11eb-adc1-0002a5d5c51b");
    static final UUID WR  = UUID.fromString("b2368521-2ee3-11eb-adc1-0002a5d5c51b");
    static final UUID NT  = UUID.fromString("b2368524-2ee3-11eb-adc1-0002a5d5c51b");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    static final byte[] PWD = "+PWC=000000".getBytes();

    static final int C_CRUISE = 0x05, C_LIGHT = 0x07, C_ZERO = 0x12, C_LOCK = 0x16, C_GEAR = 0x18, C_UNIT = 0x19;

    final Handler ui = new Handler(Looper.getMainLooper());
    BluetoothAdapter adapter;
    BluetoothLeScanner scanner;
    BluetoothGatt gatt;
    BluetoothGattCharacteristic wrChar;
    boolean scanning = false, connected = false;

    // File d'attente : Android n'accepte qu'une opération Bluetooth à la fois
    final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    boolean busy = false;

    // État décodé
    int battery = -1, gear = -1, fails = 0;
    double speed = -1, odo = -1;
    boolean zeroStart, locked, light, cruise, haveA3 = false;

    TextView tStatus, tSpeed, tBattery, tGear, tOdo, tFails, tMode, tLock, tLight, tCruise, tLog;
    final List<Button> ctrlButtons = new ArrayList<>();
    Button bConnect;

    // ---------- Interface ----------

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : null;
        buildUi();
        askPermissions();
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    TextView label(String s, int sizeSp, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    Button button(String text, int bg, int fg, View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(16);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(fg);
        btn.setBackground(round(bg, 14));
        btn.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(56), 1f);
        lp.setMargins(dp(4), dp(6), dp(4), dp(6));
        btn.setLayoutParams(lp);
        return btn;
    }

    LinearLayout row(View... views) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        for (View v : views) r.addView(v);
        return r;
    }

    TextView cell(LinearLayout parent, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(0xFF1A1D20, 12));
        c.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        c.setLayoutParams(lp);
        c.addView(label(title, 13, false, 0xFF9FB3C2));
        TextView v = label("--", 18, true, Color.WHITE);
        c.addView(v);
        parent.addView(c);
        return v;
    }

    void buildUi() {
        int orange = 0xFFFF6A13, dark = 0xFF0E0F10, card = 0xFF17191B;
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(dark);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(18), dp(14), dp(30));
        sv.addView(root);

        root.addView(label("Trottinette Jeep 2xe", 26, true, Color.WHITE));

        LinearLayout dial = new LinearLayout(this);
        dial.setOrientation(LinearLayout.VERTICAL);
        dial.setBackground(round(0xFF0B0C0D, 20));
        dial.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.setMargins(0, dp(12), 0, dp(8));
        dial.setLayoutParams(dlp);
        tStatus = label("● Non connectée", 16, true, 0xFF888888);
        dial.addView(tStatus);
        tSpeed = label("-- km/h", 48, true, Color.WHITE);
        dial.addView(tSpeed);
        LinearLayout r1 = new LinearLayout(this);
        tBattery = cell(r1, "Batterie");
        tGear = cell(r1, "Vitesse max");
        dial.addView(r1);
        LinearLayout r2 = new LinearLayout(this);
        tOdo = cell(r2, "Compteur");
        tFails = cell(r2, "Pannes signalées");
        dial.addView(r2);
        LinearLayout r3 = new LinearLayout(this);
        tMode = cell(r3, "Démarrage");
        tLock = cell(r3, "Moteur");
        dial.addView(r3);
        LinearLayout r4 = new LinearLayout(this);
        tLight = cell(r4, "Feux");
        tCruise = cell(r4, "Régulateur");
        dial.addView(r4);
        root.addView(dial);

        bConnect = button("Connecter la trottinette", orange, 0xFF111111, v -> {
            if (connected) disconnect(); else startScan();
        });
        root.addView(row(bConnect));

        root.addView(label("Démarrage", 15, true, 0xFF9FB3C2));
        root.addView(row(
                ctrl("Avec élan", card, v -> sendSetting(C_ZERO, 1, "Démarrage AVEC élan")),
                ctrl("Sans élan", card, v -> sendSetting(C_ZERO, 0, "Démarrage SANS élan"))));

        root.addView(label("Vitesse maximale", 15, true, 0xFF9FB3C2));
        root.addView(row(
                ctrl("6", card, v -> sendSetting(C_GEAR, 0, "Vitesse 6 km/h")),
                ctrl("15", card, v -> sendSetting(C_GEAR, 1, "Vitesse 15 km/h")),
                ctrl("20", card, v -> sendSetting(C_GEAR, 2, "Vitesse 20 km/h")),
                ctrl("25", card, v -> sendSetting(C_GEAR, 3, "Vitesse 25 km/h"))));

        root.addView(label("Feux et régulateur", 15, true, 0xFF9FB3C2));
        root.addView(row(
                ctrl("Feux ON", card, v -> sendSetting(C_LIGHT, 1, "Feux allumés")),
                ctrl("Feux OFF", card, v -> sendSetting(C_LIGHT, 0, "Feux éteints"))));
        root.addView(row(
                ctrl("Régulateur ON", card, v -> sendSetting(C_CRUISE, 1, "Régulateur activé")),
                ctrl("Régulateur OFF", card, v -> sendSetting(C_CRUISE, 0, "Régulateur désactivé"))));

        root.addView(label("Moteur (antivol)", 15, true, 0xFF9FB3C2));
        root.addView(row(
                ctrl("Déverrouiller", card, v -> sendSetting(C_LOCK, 0, "Moteur déverrouillé")),
                ctrl("Verrouiller", card, v -> sendSetting(C_LOCK, 1, "Moteur verrouillé"))));

        root.addView(label("Journal", 15, true, 0xFF9FB3C2));
        tLog = label("Allume la trottinette, ferme nRF Connect, puis appuie sur « Connecter ».", 12, false, 0xFFB0B8BD);
        tLog.setTypeface(Typeface.MONOSPACE);
        tLog.setBackground(round(card, 12));
        tLog.setPadding(dp(10), dp(10), dp(10), dp(10));
        root.addView(tLog);

        setContentView(sv);
        setControlsEnabled(false);
    }

    Button ctrl(String text, int bg, View.OnClickListener l) {
        Button b = button(text, bg, Color.WHITE, l);
        ctrlButtons.add(b);
        return b;
    }

    void setControlsEnabled(boolean on) {
        for (Button b : ctrlButtons) { b.setEnabled(on); b.setAlpha(on ? 1f : 0.4f); }
    }

    final StringBuilder logBuf = new StringBuilder();
    void log(String s) {
        ui.post(() -> {
            String line = String.format(Locale.FRANCE, "%tT  %s%n", System.currentTimeMillis(), s);
            logBuf.insert(0, line);
            if (logBuf.length() > 5000) logBuf.setLength(5000);
            tLog.setText(logBuf.toString());
        });
    }

    void status(String s, int color) { ui.post(() -> { tStatus.setText("● " + s); tStatus.setTextColor(color); }); }

    static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (byte x : d) { if (sb.length() > 0) sb.append('-'); sb.append(String.format("%02X", x & 0xFF)); }
        return sb.toString();
    }

    // ---------- Permissions ----------

    String[] neededPermissions() {
        if (Build.VERSION.SDK_INT >= 31)
            return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    boolean hasPermissions() {
        if (Build.VERSION.SDK_INT < 23) return true;
        for (String p : neededPermissions())
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    void askPermissions() {
        if (Build.VERSION.SDK_INT >= 23 && !hasPermissions()) requestPermissions(neededPermissions(), 1);
    }

    // ---------- Recherche et connexion ----------

    void startScan() {
        if (adapter == null) { log("Ce téléphone n'a pas de Bluetooth."); return; }
        if (!hasPermissions()) { askPermissions(); log("Autorise l'accès Bluetooth / position, puis réessaie."); return; }
        if (!adapter.isEnabled()) { log("Active le Bluetooth du téléphone (et la localisation), puis réessaie."); return; }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) { log("Recherche Bluetooth indisponible. Active la localisation."); return; }
        scanning = true;
        status("Recherche de la trottinette…", 0xFFFFC107);
        log("Recherche en cours (15 s max)…");
        scanner.startScan(scanCb);
        ui.postDelayed(() -> {
            if (scanning) {
                stopScan();
                status("Trottinette introuvable", 0xFFE53935);
                log("Aucune trottinette trouvée. Vérifie qu'elle est allumée, que nRF Connect est fermé, et que la localisation est active.");
            }
        }, 15000);
    }

    void stopScan() {
        scanning = false;
        try { if (scanner != null) scanner.stopScan(scanCb); } catch (Exception ignored) { }
    }

    final ScanCallback scanCb = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            if (!scanning) return;
            BluetoothDevice d = r.getDevice();
            String name = d.getName();
            if (name == null && r.getScanRecord() != null) name = r.getScanRecord().getDeviceName();
            boolean match = name != null && (name.toLowerCase(Locale.ROOT).startsWith("advent")
                    || name.toLowerCase(Locale.ROOT).startsWith("urban camou"));
            if (!match && r.getScanRecord() != null && r.getScanRecord().getServiceUuids() != null) {
                match = r.getScanRecord().getServiceUuids().toString().toLowerCase(Locale.ROOT).contains("b2368520");
            }
            if (!match) return;
            stopScan();
            log("Trouvée : " + name + " (" + d.getAddress() + ")");
            connect(d);
        }

        @Override
        public void onScanFailed(int errorCode) {
            scanning = false;
            log("Échec de la recherche (code " + errorCode + ").");
        }
    };

    void connect(BluetoothDevice d) {
        status("Connexion…", 0xFFFFC107);
        if (Build.VERSION.SDK_INT >= 23) gatt = d.connectGatt(this, false, gattCb, BluetoothDevice.TRANSPORT_LE);
        else gatt = d.connectGatt(this, false, gattCb);
    }

    void disconnect() {
        try { if (gatt != null) { gatt.disconnect(); gatt.close(); } } catch (Exception ignored) { }
        gatt = null; wrChar = null; connected = false;
        queue.clear(); busy = false;
        ui.post(() -> { setControlsEnabled(false); bConnect.setText("Connecter la trottinette"); });
        status("Non connectée", 0xFF888888);
        log("Déconnectée.");
    }

    final BluetoothGattCallback gattCb = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int st, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                log("Connectée, lecture des services…");
                ui.postDelayed(g::discoverServices, 600);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                boolean was = connected;
                try { g.close(); } catch (Exception ignored) { }
                gatt = null; wrChar = null; connected = false;
                queue.clear(); busy = false;
                ui.post(() -> { setControlsEnabled(false); bConnect.setText("Connecter la trottinette"); });
                status(was ? "Connexion perdue" : "Échec de connexion (code " + st + ")", 0xFFE53935);
                log("Déconnexion (code " + st + "). Appuie sur « Connecter » pour réessayer.");
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int st) {
            BluetoothGattService s = g.getService(SVC);
            if (s == null) { log("Service Jeep introuvable sur cet appareil."); disconnect(); return; }
            wrChar = s.getCharacteristic(WR);
            BluetoothGattCharacteristic nt = s.getCharacteristic(NT);
            if (wrChar == null || nt == null) { log("Caractéristiques introuvables."); disconnect(); return; }
            g.setCharacteristicNotification(nt, true);
            BluetoothGattDescriptor dsc = nt.getDescriptor(CCCD);
            if (dsc != null) {
                enqueue(() -> {
                    dsc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    if (!g.writeDescriptor(dsc)) next();
                });
            }
            enqueue(() -> writeRaw(PWD, "mot de passe"));
            connected = true;
            ui.post(() -> { setControlsEnabled(true); bConnect.setText("Déconnecter"); });
            status("Connectée : " + g.getDevice().getName(), 0xFF35D07F);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) {
            log(st == BluetoothGatt.GATT_SUCCESS ? "Notifications activées." : "Notifications : erreur " + st);
            next();
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int st) {
            if (st != BluetoothGatt.GATT_SUCCESS) log("Écriture refusée (code " + st + ").");
            next();
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] v = c.getValue();
            if (v != null) parse(v.clone());
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            if (value != null) parse(value.clone());
        }
    };

    // ---------- File d'opérations ----------

    void enqueue(Runnable r) {
        ui.post(() -> { queue.add(r); if (!busy) next0(); });
    }

    void next() { ui.postDelayed(this::next0, 150); }

    void next0() {
        Runnable r = queue.poll();
        busy = r != null;
        if (r != null) {
            try { r.run(); } catch (Exception e) { log("Erreur : " + e.getMessage()); next(); }
        }
    }

    void writeRaw(byte[] data, String what) {
        if (gatt == null || wrChar == null) { next(); return; }
        wrChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        wrChar.setValue(data);
        boolean ok = gatt.writeCharacteristic(wrChar);
        log((ok ? "Envoyé " : "Échec d'envoi ") + what + " : " + hex(data));
        if (!ok) next();
    }

    static byte[] cmd(int code, int value) {
        int x = 0xAA ^ code ^ 0x06 ^ value;
        return new byte[]{(byte) 0xAA, (byte) code, 0x06, (byte) value, (byte) x, (byte) 0xBB};
    }

    void sendSetting(int code, int value, String what) {
        if (!connected) { log("Pas connectée."); return; }
        enqueue(() -> writeRaw(PWD, "mot de passe"));
        enqueue(() -> writeRaw(cmd(code, value), what));
    }

    // ---------- Décodage des trames ----------

    void parse(byte[] d) {
        if (d.length < 8 || (d[0] & 0xFF) != 0xAA) return;
        int type = d[1] & 0xFF;
        if (type == 0xA1) {
            battery = d[3] & 0xFF;
            speed = (((d[4] & 0xFF) << 8) + (d[5] & 0xFF)) / 10.0;
        } else if (type == 0xA2) {
            odo = (((d[5] & 0xFF) << 16) + ((d[6] & 0xFF) << 8) + (d[7] & 0xFF)) / 10.0;
        } else if (type == 0xA3) {
            fails = d[3] & 0xFF;
            locked = (d[4] & 1) != 0;
            light = (d[4] & 16) != 0;
            gear = (d[5] & 0xFF) >> 4;
            zeroStart = (d[6] & 16) == 0;
            cruise = (d[6] & 1) != 0;
            haveA3 = true;
            log("État : " + hex(d));
        } else return;
        ui.post(this::render);
    }

    void render() {
        if (speed >= 0) tSpeed.setText(String.format(Locale.FRANCE, "%.1f km/h", speed));
        if (battery >= 0) tBattery.setText(battery + " %");
        if (odo >= 0) tOdo.setText(String.format(Locale.FRANCE, "%.1f km", odo));
        if (!haveA3) return;
        String[] gears = {"6 km/h", "15 km/h", "20 km/h", "25 km/h"};
        tGear.setText(gear >= 0 && gear < gears.length ? gears[gear] : "niveau " + gear);
        StringBuilder f = new StringBuilder();
        if ((fails & 64) != 0) f.append("frein ");
        if ((fails & 32) != 0) f.append("communication ");
        if ((fails & 16) != 0) f.append("contrôleur ");
        if ((fails & 8) != 0) f.append("phase moteur ");
        if ((fails & 4) != 0) f.append("batterie ");
        if ((fails & 2) != 0) f.append("accélérateur ");
        tFails.setText(f.length() == 0 ? "aucune" : f.toString().trim());
        tFails.setTextColor(f.length() == 0 ? 0xFF35D07F : 0xFFFF5252);
        tMode.setText(zeroStart ? "sans élan" : "avec élan");
        tLock.setText(locked ? "verrouillé" : "libre");
        tLock.setTextColor(locked ? 0xFFFF5252 : 0xFF35D07F);
        tLight.setText(light ? "allumés" : "éteints");
        tCruise.setText(cruise ? "activé" : "désactivé");
    }

    @Override
    protected void onDestroy() {
        stopScan();
        try { if (gatt != null) { gatt.disconnect(); gatt.close(); } } catch (Exception ignored) { }
        super.onDestroy();
    }
}
