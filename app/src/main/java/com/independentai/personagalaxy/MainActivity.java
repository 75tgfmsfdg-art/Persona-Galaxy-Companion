package com.independentai.personagalaxy;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.DhcpInfo;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLConnection;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

/** Owner-paired Persona client for Android 8 and later. */
public final class MainActivity extends Activity {
    private static final String DEFAULT_SERVER = "https://persona.example.com";
    private static final String PREFS = "persona_galaxy_settings";
    private static final long IDLE_LOCK_MS = 180_000L;
    private static final int NAVY = Color.rgb(10, 16, 32);
    private static final int PANEL = Color.rgb(17, 27, 46);
    private static final int INPUT = Color.rgb(12, 21, 38);
    private static final int LINE = Color.rgb(38, 54, 80);
    private static final int MUTED = Color.rgb(154, 171, 194);
    private static final int TEAL = Color.rgb(68, 214, 196);
    private static final int TEXT = Color.rgb(232, 239, 248);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ArrayList<SessionItem> sessions = new ArrayList<>();
    private final Runnable idleLock = new Runnable() {
        @Override public void run() {
            if (activeToken != null) lockSession("Persona locked after three minutes without activity. Unlock with your fingerprint.");
        }
    };

    private TokenVault vault;
    private String activeToken;
    private String serverUrl;
    private String currentSessionId;
    private LinearLayout root;
    private FrameLayout content;
    private LinearLayout pairScreen;
    private ScrollView pairScrollScreen;
    private LinearLayout unlockScreen;
    private LinearLayout chatScreen;
    private LinearLayout networkScreen;
    private TextView status;
    private TextView connection;
    private TextView transcript;
    private TextView chatStatus;
    private TextView networkSummary;
    private EditText serverInput;
    private EditText codeInput;
    private EditText deviceNameInput;
    private EditText messageInput;
    private Button pairButton;
    private Spinner sessionSpinner;
    private CheckBox allowCloud;
    private CheckBox allowSensitive;
    private ArrayAdapter<SessionItem> sessionsAdapter;
    private boolean ignoreSpinner;

    private static final class SessionItem {
        final String id;
        final String title;
        SessionItem(String id, String title) { this.id = id; this.title = title; }
        @Override public String toString() { return title; }
    }

    private static final class ApiException extends Exception {
        final int statusCode;
        ApiException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(NAVY);
        getWindow().setNavigationBarColor(NAVY);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        vault = new TokenVault(this);
        serverUrl = getSharedPreferences(PREFS, MODE_PRIVATE).getString("server", DEFAULT_SERVER);
        buildInterface();
        if (vault.hasToken()) showUnlock("Your Persona pairing is saved securely on this phone.");
        else showPair();
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        if (activeToken != null) {
            handler.removeCallbacks(idleLock);
            handler.postDelayed(idleLock, IDLE_LOCK_MS);
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        IntentResult result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (result != null) {
            if (result.getContents() == null) {
                setStatus("QR scan cancelled. You can still enter the one-time code manually.");
            } else {
                acceptPairingQr(result.getContents());
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override protected void onStop() {
        if (!isChangingConfigurations() && activeToken != null) {
            // Clear the live bearer token whenever the app leaves the foreground.
            lockSession("Persona is locked while the app is in the background. Unlock with your fingerprint.");
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        activeToken = null;
        super.onDestroy();
    }

    private void buildInterface() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(14), dp(18), dp(12));
        root.setBackgroundColor(NAVY);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = text("Persona", 23, TEXT, true);
        header.addView(brand, new LinearLayout.LayoutParams(0, dp(42), 1));
        connection = text("Secure phone companion", 12, MUTED, false);
        connection.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        header.addView(connection, new LinearLayout.LayoutParams(0, dp(42), 1));
        root.addView(header);

        status = text("", 12, MUTED, false);
        status.setPadding(dp(2), dp(4), dp(2), dp(8));
        root.addView(status);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        pairScreen = buildPairScreen();
        pairScrollScreen = new ScrollView(this);
        pairScrollScreen.setFillViewport(true);
        pairScrollScreen.setClipToPadding(false);
        pairScrollScreen.setVerticalScrollBarEnabled(true);
        pairScrollScreen.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        pairScrollScreen.addView(pairScreen, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        unlockScreen = buildUnlockScreen();
        chatScreen = buildChatScreen();
        networkScreen = buildNetworkScreen();
        content.addView(pairScrollScreen, frameParams());
        content.addView(unlockScreen, frameParams());
        content.addView(chatScreen, frameParams());
        content.addView(networkScreen, frameParams());
        setContentView(root);
    }

    private LinearLayout buildPairScreen() {
        LinearLayout panel = panel();
        panel.addView(text("Connect to Persona", 18, TEXT, true));
        panel.addView(text("Use the private your Persona server address and a fresh one-time code from Persona on the desktop. your Persona server must approve this Galaxy before it receives access.", 13, MUTED, false), spaced());

        panel.addView(label("Private Persona address"));
        serverInput = input(serverUrl, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        serverInput.setSingleLine(true);
        panel.addView(serverInput, spaced());

        panel.addView(label("One-time pairing code"));
        codeInput = input("", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        codeInput.setSingleLine(true);
        panel.addView(codeInput, spaced());
        panel.addView(action("Scan Persona desktop QR", LINE, TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) { launchPairingQrScan(); }
        }), spaced());
        panel.addView(text("Camera access is requested only when you choose to scan. Manual code entry remains available.", 11, MUTED, false), spaced());

        panel.addView(label("Device name"));
        deviceNameInput = input("Galaxy S7", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME);
        deviceNameInput.setSingleLine(true);
        panel.addView(deviceNameInput, spaced());

        pairButton = action("Request desktop approval", TEAL, Color.rgb(9, 32, 42), new View.OnClickListener() {
            @Override public void onClick(View v) { beginPairing(); }
        });
        panel.addView(pairButton, spaced());
        panel.addView(text("Traffic uses HTTPS only. The owner API token and cloud API key are never placed in this app.", 11, MUTED, false), spaced());
        return panel;
    }

    private LinearLayout buildUnlockScreen() {
        LinearLayout panel = panel();
        panel.addView(text("Unlock Persona", 18, TEXT, true));
        TextView hint = text("Your paired-device token is encrypted by Android Keystore. Fingerprint verification is required to unlock it.", 13, MUTED, false);
        hint.setPadding(0, dp(8), 0, dp(16));
        panel.addView(hint);
        Button unlock = action("Unlock with fingerprint", TEAL, Color.rgb(9, 32, 42), new View.OnClickListener() {
            @Override public void onClick(View v) { unlockSavedPairing(); }
        });
        panel.addView(unlock, spaced());
        panel.addView(action("Forget this phone pairing", LINE, TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) { confirmForget(); }
        }), spaced());
        panel.addView(text("For server-side protection, also remove a lost phone from Persona's paired-device list on your Persona server.", 11, MUTED, false), spaced());
        return panel;
    }

    private LinearLayout buildChatScreen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);

        LinearLayout tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        sessionSpinner = new Spinner(this);
        sessionsAdapter = new ArrayAdapter<SessionItem>(this, android.R.layout.simple_spinner_item, sessions);
        sessionsAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sessionSpinner.setAdapter(sessionsAdapter);
        sessionSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (ignoreSpinner || position < 0 || position >= sessions.size()) return;
                openSession(sessions.get(position));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        tools.addView(sessionSpinner, new LinearLayout.LayoutParams(0, dp(46), 1));
        tools.addView(action("＋", PANEL, TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) { createSession(); }
        }), new LinearLayout.LayoutParams(dp(48), dp(42)));
        tools.addView(action("Lock", PANEL, TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) { lockSession("Persona locked. Unlock with your fingerprint."); }
        }), new LinearLayout.LayoutParams(dp(62), dp(42)));
        screen.addView(tools);

        chatStatus = text("", 11, MUTED, false);
        chatStatus.setPadding(dp(2), dp(4), dp(2), dp(4));
        screen.addView(chatStatus);

        screen.addView(action("Network status & diagnostics", LINE, TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) { showNetwork(); }
        }), spaced());

        ScrollView messageScroll = new ScrollView(this);
        messageScroll.setFillViewport(false);
        transcript = text("", 14, TEXT, false);
        transcript.setGravity(Gravity.TOP | Gravity.LEFT);
        transcript.setPadding(dp(12), dp(10), dp(12), dp(14));
        transcript.setBackground(background(INPUT, LINE, 12));
        messageScroll.addView(transcript);
        LinearLayout.LayoutParams transcriptParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        transcriptParams.setMargins(0, dp(4), 0, dp(8));
        screen.addView(messageScroll, transcriptParams);

        messageInput = input("Write a message…", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        messageInput.setGravity(Gravity.TOP | Gravity.LEFT);
        messageInput.setMinLines(2);
        messageInput.setMaxLines(5);
        messageInput.setFilters(new InputFilter[] { new InputFilter.LengthFilter(12000) });
        screen.addView(messageInput, spaced());

        allowCloud = new CheckBox(this);
        allowCloud.setText("Allow cloud routing for this message if needed");
        allowCloud.setTextColor(TEXT);
        allowCloud.setTextSize(12);
        screen.addView(allowCloud);

        allowSensitive = new CheckBox(this);
        allowSensitive.setText("Also approve cloud use for sensitive information in this message");
        allowSensitive.setTextColor(TEXT);
        allowSensitive.setTextSize(12);
        screen.addView(allowSensitive);

        screen.addView(action("Send", TEAL, Color.rgb(9, 32, 42), new View.OnClickListener() {
            @Override public void onClick(View v) { sendMessage(); }
        }), spaced());
        return screen;
    }

    private LinearLayout buildNetworkScreen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        LinearLayout panel = panel();
        panel.addView(text("Network diagnostics", 18, TEXT, true));
        panel.addView(text("Read-only checks for this phone’s Wi-Fi, VPN transport, default gateway, and private Persona service. No SSID, location, or message content is collected.", 12, MUTED, false), spaced());
        networkSummary = text("Tap Refresh to read the current network state.", 13, TEXT, false);
        networkSummary.setGravity(Gravity.TOP | Gravity.LEFT);
        networkSummary.setPadding(dp(12), dp(12), dp(12), dp(12));
        networkSummary.setBackground(background(INPUT, LINE, 12));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(networkSummary);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        summaryParams.setMargins(0, dp(8), 0, dp(10));
        screen.addView(scroll, summaryParams);
        screen.addView(action("Refresh network state", LINE, TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) { refreshNetworkStatus(); }
        }), spaced());
        screen.addView(action("Check router + Persona", TEAL, Color.rgb(9, 32, 42), new View.OnClickListener() {
            @Override public void onClick(View v) { runNetworkProbes(); }
        }), spaced());
        screen.addView(action("Back to Persona chat", PANEL, TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) { showChat(); }
        }), spaced());
        panel.addView(screen, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return panel;
    }

    private void showPair() {
        pairScrollScreen.setVisibility(View.VISIBLE);
        unlockScreen.setVisibility(View.GONE);
        chatScreen.setVisibility(View.GONE);
        networkScreen.setVisibility(View.GONE);
        connection.setText("Not paired");
        status.setText("Private connection · owner approval required");
        if (serverInput != null) serverInput.setText(serverUrl);
        pairScrollScreen.post(new Runnable() {
            @Override public void run() { pairScrollScreen.scrollTo(0, 0); }
        });
    }

    private void showUnlock(String message) {
        pairScrollScreen.setVisibility(View.GONE);
        unlockScreen.setVisibility(View.VISIBLE);
        chatScreen.setVisibility(View.GONE);
        networkScreen.setVisibility(View.GONE);
        connection.setText("Paired · locked");
        status.setText(message);
    }

    private void showChat() {
        pairScrollScreen.setVisibility(View.GONE);
        unlockScreen.setVisibility(View.GONE);
        chatScreen.setVisibility(View.VISIBLE);
        networkScreen.setVisibility(View.GONE);
        connection.setText("Private · Persona");
        status.setText("Cloud use is controlled per message");
    }

    private void showNetwork() {
        if (activeToken == null) {
            lockSession("Unlock Persona before opening network diagnostics.");
            return;
        }
        pairScrollScreen.setVisibility(View.GONE);
        unlockScreen.setVisibility(View.GONE);
        chatScreen.setVisibility(View.GONE);
        networkScreen.setVisibility(View.VISIBLE);
        connection.setText("Read-only diagnostics");
        status.setText("No router settings or phone settings are changed");
        refreshNetworkStatus();
    }

    private void refreshNetworkStatus() {
        if (networkSummary != null) networkSummary.setText(readNetworkState());
    }

    private String readNetworkState() {
        StringBuilder out = new StringBuilder();
        out.append("Phone: ").append(android.os.Build.MODEL).append(" · Android ")
                .append(android.os.Build.VERSION.RELEASE).append(" (API ")
                .append(android.os.Build.VERSION.SDK_INT).append(")\n\n");
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        boolean vpn = false;
        boolean validatedWifi = false;
        if (cm != null) {
            Network active = cm.getActiveNetwork();
            NetworkCapabilities activeCaps = active == null ? null : cm.getNetworkCapabilities(active);
            vpn = activeCaps != null && activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            if (activeCaps != null) {
                out.append("Default network: ")
                        .append(activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ? "VPN" :
                                activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi" :
                                activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "cellular" : "other")
                        .append(activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                                ? " · internet validated by Android" : " · not validated by Android").append("\n");
            } else {
                out.append("Default network: unavailable\n");
            }
            Network[] networks = cm.getAllNetworks();
            for (Network network : networks) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    validatedWifi = true;
                }
            }
        } else {
            out.append("Network service: unavailable\n");
        }
        out.append("VPN transport: ").append(vpn ? "active" : "not the current default network").append("\n");
        out.append("Wi-Fi internet validation: ").append(validatedWifi ? "validated" : "not confirmed").append("\n");

        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        String gateway = null;
        if (wifi == null || !wifi.isWifiEnabled()) {
            out.append("Wi-Fi: disabled or unavailable\n");
        } else {
            WifiInfo info = wifi.getConnectionInfo();
            if (info == null || info.getNetworkId() < 0) {
                out.append("Wi-Fi: enabled, not connected\n");
            } else {
                out.append("Wi-Fi: connected\n");
                int rssi = info.getRssi();
                out.append("Signal: ").append(rssi <= -127 ? "unknown" : rssi + " dBm").append("\n");
                int speed = info.getLinkSpeed();
                out.append("Link rate: ").append(speed < 0 ? "unknown" : speed + " Mbps").append("\n");
                int frequency = info.getFrequency();
                if (frequency > 0) out.append("Radio band: ").append(frequency >= 4900 ? "5 GHz" : "2.4 GHz").append(" (" + frequency + " MHz)\n");
                int ip = info.getIpAddress();
                if (ip != 0) out.append("Local IPv4: ").append(littleEndianIpv4(ip)).append("\n");
            }
            DhcpInfo dhcp = wifi.getDhcpInfo();
            if (dhcp != null && dhcp.gateway != 0) gateway = littleEndianIpv4(dhcp.gateway);
        }
        out.append("Default gateway: ").append(gateway == null ? "unavailable" : gateway).append("\n");
        out.append("\nTap ‘Check router + Persona’ for a TCP connection probe to gateway port 80 and an HTTPS GET to Persona’s health endpoint. The app sends its device token in the Authorization header to the configured server; no chat or router configuration is sent.");
        return out.toString();
    }

    private String littleEndianIpv4(int value) {
        return (value & 0xff) + "." + ((value >> 8) & 0xff) + "."
                + ((value >> 16) & 0xff) + "." + ((value >> 24) & 0xff);
    }

    private void runNetworkProbes() {
        if (activeToken == null) {
            lockSession("Unlock Persona before running network diagnostics.");
            return;
        }
        final String token = activeToken;
        final String gateway = readGateway();
        networkSummary.setText(readNetworkState() + "\n\nChecking gateway and private Persona service…");
        worker.execute(new Runnable() {
            @Override public void run() {
                final String routerResult = probeGateway(gateway);
                String personaResult;
                try {
                    api("/api/health", "GET", null, token);
                    personaResult = "Persona HTTPS health endpoint: reachable";
                } catch (Exception ex) {
                    personaResult = "Persona HTTPS health endpoint: unavailable (check Wi-Fi, Tailscale, and your Persona server)";
                }
                final String result = readNetworkState() + "\n\nRouter probe: " + routerResult
                        + "\n" + personaResult + "\nThe Persona request used this app's device token over HTTPS; no chat or router configuration was sent.";
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (activeToken != null && networkSummary != null) networkSummary.setText(result);
                    }
                });
            }
        });
    }

    private String readGateway() {
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wifi == null || !wifi.isWifiEnabled()) return null;
        DhcpInfo dhcp = wifi.getDhcpInfo();
        return dhcp == null || dhcp.gateway == 0 ? null : littleEndianIpv4(dhcp.gateway);
    }

    private String probeGateway(String gateway) {
        if (gateway == null) return "default gateway not available";
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(gateway, 80), 1800);
            return "gateway " + gateway + " accepted TCP on port 80 (no HTTP request sent)";
        } catch (Exception ex) {
            return "no TCP service detected at " + gateway + ":80; gateway may still route normally";
        } finally {
            try { socket.close(); } catch (Exception ignored) { }
        }
    }

    private void beginPairing() {
        if (!vault.canUseFingerprint()) {
            setStatus("No fingerprint is enrolled on this phone. Add one in Android Settings before requesting approval; no pairing request was sent.");
            return;
        }
        String enteredCode = codeInput.getText().toString().trim();
        String enteredName = deviceNameInput.getText().toString().trim();
        String enteredUrl = normalizeServerUrl(serverInput.getText().toString());
        if (enteredUrl == null) { setStatus("Enter a valid HTTPS address."); return; }
        if (enteredCode.length() < 8) { setStatus("Enter the one-time code shown by Persona on your Persona server."); return; }
        if (enteredName.isEmpty()) enteredName = "Galaxy S7";
        final String deviceName = enteredName;
        final String code = enteredCode;
        pairButton.setEnabled(false);
        pairButton.setText("Waiting for approval…");
        serverUrl = enteredUrl;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("server", serverUrl).apply();
        codeInput.setText("");
        setStatus("Requesting approval from your Persona server…");
        worker.execute(new Runnable() {
            @Override public void run() {
                String token = null;
                String error = null;
                String requestId = null;
                try {
                    JSONObject payload = new JSONObject();
                    payload.put("code", code);
                    payload.put("device_name", deviceName);
                    JSONObject request = (JSONObject) api("/api/devices/pair", "POST", payload, null);
                    requestId = request.getString("request_id");
                    long deadline = System.currentTimeMillis() + 180_000L;
                    while (System.currentTimeMillis() < deadline) {
                        Thread.sleep(1200L);
                        JSONObject state = (JSONObject) api("/api/devices/pair-status/" + requestId, "GET", null, null);
                        String value = state.optString("status", "unavailable");
                        if ("approved".equals(value) && state.has("device_token")) {
                            token = state.getString("device_token");
                            break;
                        }
                        if ("rejected".equals(value)) throw new Exception("your Persona server rejected this phone request.");
                        if ("expired".equals(value) || "unavailable".equals(value)) throw new Exception("The pairing request expired or is no longer available. Start again on your Persona server.");
                    }
                    if (token == null) throw new Exception("The desktop approval timed out. Start a new pairing request.");
                } catch (Exception ex) { error = safeMessage(ex); }

                final String deliveredToken = token;
                final String pairingError = error;
                final String deliveredRequestId = requestId;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (pairingError != null) {
                            pairButton.setEnabled(true);
                            pairButton.setText("Request desktop approval");
                            setStatus(pairingError);
                            return;
                        }
                        setStatus("Approved. Confirm your fingerprint to protect this pairing on the phone.");
                        vault.encryptAndStore(deliveredToken, new TokenVault.Callback() {
                            @Override public void onSuccess(String savedToken) {
                                worker.execute(new Runnable() {
                                    @Override public void run() {
                                        try {
                                            api("/api/devices/pair-status/" + deliveredRequestId + "/received", "POST", null, savedToken);
                                        } catch (Exception ignored) {
                                            vault.forget();
                                            runOnUiThread(new Runnable() { @Override public void run() { setStatus("The one-time token could not be confirmed. The local pairing was cleared; start again from your Persona server."); showPair(); } });
                                            return;
                                        }
                                        activateToken(savedToken);
                                    }
                                });
                            }
                            @Override public void onFailure(String message) {
                                vault.forget();
                                pairButton.setEnabled(true);
                                pairButton.setText("Request desktop approval");
                                setStatus(message + " The one-time token was not confirmed; start a fresh request on your Persona server after fingerprint setup.");
                            }
                        });
                    }
                });
            }
        });
    }

    private void launchPairingQrScan() {
        IntentIntegrator scanner = new IntentIntegrator(this);
        scanner.setDesiredBarcodeFormats(IntentIntegrator.QR_CODE);
        scanner.setPrompt("Scan the QR shown in Persona on your Persona server");
        scanner.setBeepEnabled(false);
        scanner.setOrientationLocked(false);
        scanner.initiateScan();
    }

    private void acceptPairingQr(String contents) {
        Uri scanned = Uri.parse(contents);
        Uri configured = Uri.parse(serverUrl);
        int scannedPort = scanned.getPort() == -1 ? 443 : scanned.getPort();
        int configuredPort = configured.getPort() == -1 ? 443 : configured.getPort();
        boolean trustedOrigin = "https".equalsIgnoreCase(scanned.getScheme())
                && scanned.getUserInfo() == null
                && configured.getHost() != null
                && scanned.getHost() != null
                && configured.getHost().equalsIgnoreCase(scanned.getHost())
                && scannedPort == configuredPort
                && "/mobile".equals(scanned.getPath())
                && scanned.getEncodedQuery() == null;
        String fragment = scanned.getEncodedFragment();
        if (!trustedOrigin || fragment == null || !fragment.startsWith("pair=") || fragment.indexOf('&') >= 0) {
            setStatus("This QR is not a valid Persona pairing link for the configured your Persona server server. Use a fresh QR from Persona on your Persona server.");
            return;
        }

        String code = Uri.decode(fragment.substring("pair=".length()));
        if (code.length() < 8 || code.length() > 128 || !code.matches("[A-Za-z0-9_-]+")) {
            setStatus("The QR did not contain a valid one-time Persona code. Generate a fresh pairing QR on your Persona server.");
            return;
        }
        if (!vault.canUseFingerprint()) {
            setStatus("No fingerprint is enrolled on this phone. Add one in Android Settings before pairing; the scanned one-time code was discarded.");
            return;
        }
        codeInput.setText(code);
        beginPairing();
    }

    private void unlockSavedPairing() {
        setStatus("Verify your fingerprint to unlock the saved pairing.");
        vault.unlock(new TokenVault.Callback() {
            @Override public void onSuccess(String token) {
                worker.execute(new Runnable() {
                    @Override public void run() {
                        try {
                            api("/api/health", "GET", null, token);
                            activateToken(token);
                        } catch (Exception ex) {
                            boolean revoked = ex instanceof ApiException
                                    && (((ApiException) ex).statusCode == 401 || ((ApiException) ex).statusCode == 403);
                            if (revoked) vault.forget();
                            runOnUiThread(new Runnable() { @Override public void run() {
                                if (revoked) {
                                    setStatus("Persona no longer accepts this pairing. Its local copy was removed; request a new pairing from your Persona server.");
                                    showPair();
                                } else {
                                    showUnlock("Persona is unreachable right now. Your encrypted pairing is retained; reconnect to the tailnet and try again.");
                                }
                            } });
                        }
                    }
                });
            }
            @Override public void onFailure(String message) { setStatus(message); }
        });
    }

    private void activateToken(String token) {
        activeToken = token;
        handler.removeCallbacks(idleLock);
        handler.postDelayed(idleLock, IDLE_LOCK_MS);
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (activeToken == null) return;
                showChat();
                refreshSessions();
            }
        });
    }

    private void lockSession(String message) {
        handler.removeCallbacks(idleLock);
        activeToken = null;
        if (vault != null && vault.hasToken()) showUnlock(message);
        else showPair();
    }

    private void refreshSessions() {
        final String token = activeToken;
        if (token == null) return;
        setChatStatus("Loading saved conversations…");
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    JSONArray list = (JSONArray) api("/api/sessions", "GET", null, token);
                    ArrayList<SessionItem> loaded = new ArrayList<>();
                    for (int i = 0; i < list.length(); i++) {
                        JSONObject row = list.getJSONObject(i);
                        loaded.add(new SessionItem(row.getString("id"), row.optString("title", "Conversation")));
                    }
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!token.equals(activeToken)) return;
                            sessions.clear();
                            sessions.addAll(loaded);
                            sessionsAdapter.notifyDataSetChanged();
                            if (sessions.isEmpty()) createSession();
                            else {
                                int selection = 0;
                                for (int i = 0; i < sessions.size(); i++) if (sessions.get(i).id.equals(currentSessionId)) selection = i;
                                ignoreSpinner = true;
                                sessionSpinner.setSelection(selection, false);
                                ignoreSpinner = false;
                                openSession(sessions.get(selection));
                            }
                            setChatStatus("Connected · saved on your Persona server");
                        }
                    });
                } catch (Exception ex) { runOnUiThread(new Runnable() { @Override public void run() { if (token.equals(activeToken)) setChatStatus("Could not load sessions: " + safeMessage(ex)); } }); }
            }
        });
    }

    private void createSession() {
        final String token = activeToken;
        if (token == null) return;
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject body = new JSONObject(); body.put("title", "New conversation");
                    JSONObject created = (JSONObject) api("/api/sessions", "POST", body, token);
                    currentSessionId = created.getString("id");
                    refreshSessions();
                } catch (Exception ex) { runOnUiThread(new Runnable() { @Override public void run() { if (token.equals(activeToken)) setChatStatus("Could not create a conversation: " + safeMessage(ex)); } }); }
            }
        });
    }

    private void openSession(SessionItem item) {
        final String token = activeToken;
        if (token == null || item == null) return;
        currentSessionId = item.id;
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject session = (JSONObject) api("/api/sessions/" + item.id, "GET", null, token);
                    JSONArray messages = session.optJSONArray("messages");
                    StringBuilder output = new StringBuilder();
                    if (messages != null) for (int i = 0; i < messages.length(); i++) {
                        JSONObject message = messages.getJSONObject(i);
                        String role = message.optString("role", "assistant");
                        output.append("user".equals(role) ? "YOU\n" : "PERSONA\n");
                        output.append(message.optString("content", ""));
                        String provider = message.optString("provider", "");
                        String model = message.optString("model", "");
                        if (!provider.isEmpty() || !model.isEmpty()) output.append("\n[").append(provider).append(provider.isEmpty() || model.isEmpty() ? "" : " · ").append(model).append("]");
                        output.append("\n\n");
                    }
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!token.equals(activeToken)) return;
                            transcript.setText(output.length() == 0 ? "Start a conversation with Persona." : output.toString());
                            setChatStatus("Conversation saved on your Persona server");
                        }
                    });
                } catch (Exception ex) { runOnUiThread(new Runnable() { @Override public void run() { if (token.equals(activeToken)) setChatStatus("Could not open this conversation: " + safeMessage(ex)); } }); }
            }
        });
    }

    private void sendMessage() {
        final String token = activeToken;
        final String text = messageInput.getText().toString().trim();
        final String sessionId = currentSessionId;
        if (token == null || text.isEmpty() || sessionId == null) return;
        final boolean cloud = allowCloud.isChecked();
        final boolean sensitive = cloud && allowSensitive.isChecked();
        messageInput.setText("");
        allowCloud.setChecked(false);
        allowSensitive.setChecked(false);
        setChatStatus("Persona is working…");
        appendTranscript("YOU", text);
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject body = new JSONObject();
                    body.put("message", text);
                    body.put("session_id", sessionId);
                    body.put("allow_cloud", cloud);
                    body.put("allow_sensitive_cloud", sensitive);
                    JSONObject result = (JSONObject) api("/api/chat", "POST", body, token);
                    String answer = result.optString("answer", "");
                    String meta = result.optString("provider", "") + " · " + result.optString("model", "") + " · " + result.optString("route_reason", "");
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!token.equals(activeToken)) return;
                            currentSessionId = result.optString("session_id", sessionId);
                            appendTranscript("PERSONA", answer + "\n[" + meta + "]");
                            setChatStatus(result.has("warning") ? result.optString("warning") : "Reply saved on your Persona server");
                            refreshSessions();
                        }
                    });
                } catch (Exception ex) {
                    runOnUiThread(new Runnable() { @Override public void run() { if (token.equals(activeToken)) setChatStatus("Message could not be completed: " + safeMessage(ex)); } });
                }
            }
        });
    }

    private Object api(String path, String method, JSONObject body, String token) throws Exception {
        URL url = new URL(serverUrl + path);
        URLConnection raw = url.openConnection();
        if (!(raw instanceof HttpsURLConnection)) throw new Exception("HTTPS is required.");
        HttpsURLConnection connection = (HttpsURLConnection) raw;
        connection.setRequestMethod(method);
        connection.setConnectTimeout(12_000);
        connection.setReadTimeout(180_000);
        connection.setUseCaches(false);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "application/json");
        if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = connection.getOutputStream()) { out.write(bytes); }
        }
        int code = connection.getResponseCode();
        InputStream stream = code >= 200 && code < 300 ? connection.getInputStream() : connection.getErrorStream();
        String response = stream == null ? "" : readBody(stream);
        connection.disconnect();
        if (code < 200 || code >= 300) {
            String detail = "HTTP " + code;
            try { detail = new JSONObject(response).optString("detail", detail); } catch (Exception ignored) { }
            throw new ApiException(code, detail);
        }
        if (response.isEmpty()) return new JSONObject();
        return new JSONTokener(response).nextValue();
    }

    private String readBody(InputStream input) throws Exception {
        try (InputStream stream = input; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                if (bytes.size() + count > 1_000_000) throw new Exception("Persona response was too large.");
                bytes.write(buffer, 0, count);
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private String normalizeServerUrl(String value) {
        if (value == null) return null;
        String result = value.trim();
        while (result.endsWith("/")) result = result.substring(0, result.length() - 1);
        if (!result.startsWith("https://") || result.length() < 12 || result.contains("@") || result.contains("#") || result.contains("?")) return null;
        try {
            URL parsed = new URL(result);
            if (parsed.getHost().isEmpty() || parsed.getUserInfo() != null || !(parsed.getPath().isEmpty() || "/".equals(parsed.getPath()))) return null;
            if (!parsed.getHost().toLowerCase(Locale.ROOT).endsWith(".ts.net")) return null;
        } catch (Exception ex) { return null; }
        return result;
    }

    private void confirmForget() {
        new AlertDialog.Builder(this)
                .setTitle("Forget this phone pairing?")
                .setMessage("This clears the encrypted token from this phone. Also remove the Galaxy from Persona's paired-device list on your Persona server to revoke server access.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Forget", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        vault.forget();
                        activeToken = null;
                        showPair();
                    }
                })
                .show();
    }

    private void appendTranscript(String speaker, String value) {
        String current = transcript.getText().toString();
        if (current.equals("Start a conversation with Persona.")) current = "";
        transcript.setText(current + (current.isEmpty() ? "" : "\n\n") + speaker + "\n" + value);
    }

    private void setStatus(String value) { status.setText(value); }
    private void setChatStatus(String value) { chatStatus.setText(value); }

    private String safeMessage(Exception ex) {
        if (ex instanceof ApiException) {
            int code = ((ApiException) ex).statusCode;
            if (code == 401 || code == 403) return "Persona could not verify this phone's approval. Check that Galaxy remains approved on your Persona server.";
            if (code == 429) return "Persona paused this request because a usage limit was reached.";
            if (code >= 500) return "Persona's service had a problem completing this request. Check your Persona server and try again.";
            return "Persona rejected this request. Review the request and try again.";
        }

        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof javax.net.ssl.SSLException || cause instanceof java.security.cert.CertificateException) {
                return "Secure connection could not be verified. Check Tailscale and your Persona server's server certificate.";
            }
            if (cause instanceof UnknownHostException) {
                return "Persona's private server name could not be found. Check Wi-Fi and Tailscale.";
            }
            if (cause instanceof SocketTimeoutException) {
                return "Persona took too long to respond. Check the connection and local model, then try again.";
            }
            if (cause instanceof ConnectException || cause instanceof NoRouteToHostException || cause instanceof SocketException) {
                return "Persona could not be reached. Check Wi-Fi, Tailscale, and whether your Persona server is online.";
            }
            cause = cause.getCause();
        }

        String value = ex.getMessage();
        if (value != null && (value.contains("SSL") || value.contains("certificate") || value.contains("Trust anchor"))) {
            return "Secure connection could not be verified. Check Tailscale and your Persona server's server certificate.";
        }
        return "Persona could not complete the request. Check the private connection and try again.";
    }

    private LinearLayout panel() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(16), dp(16), dp(16));
        layout.setBackground(background(PANEL, LINE, 16));
        return layout;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private TextView label(String value) {
        TextView view = text(value, 12, TEXT, true);
        view.setPadding(0, dp(7), 0, dp(2));
        return view;
    }

    private EditText input(String value, int type) {
        EditText edit = new EditText(this);
        edit.setSingleLine(false);
        edit.setText(value);
        edit.setTextSize(14);
        edit.setTextColor(TEXT);
        edit.setHintTextColor(MUTED);
        edit.setInputType(type);
        edit.setPadding(dp(12), dp(9), dp(12), dp(9));
        edit.setBackground(background(INPUT, LINE, 10));
        return edit;
    }

    private Button action(String title, int color, int textColor, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(title);
        button.setTextSize(13);
        button.setTextColor(textColor);
        button.setAllCaps(false);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setBackground(background(color, color == TEAL ? TEAL : LINE, 12));
        button.setOnClickListener(listener);
        return button;
    }

    private GradientDrawable background(int fill, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1), stroke);
        return shape;
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(7);
        return params;
    }

    private FrameLayout.LayoutParams frameParams() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
}


