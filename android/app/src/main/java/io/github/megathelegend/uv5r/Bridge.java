package io.github.megathelegend.uv5r;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.WebExtension;

import java.util.ArrayList;
import java.util.List;

/** Answers the page's Web Bluetooth calls (assets/ble/page.js). Only our own site may call. */
final class Bridge implements WebExtension.MessageDelegate, WebExtension.PortDelegate, Ble.Listener {
    interface Host {
        Activity activity();
        void keepScreenOn(boolean on);
        /** Runs then when the Bluetooth permissions are there, refused when not. */
        void withBluetooth(Runnable then, Runnable refused);
    }

    private final Host host;
    private final Ble ble;
    private final SharedPreferences prefs;
    private WebExtension.Port port;
    private long cancelled;

    Bridge(Host host) {
        this.host = host;
        ble = Ble.get(host.activity());
        ble.listener = this;
        prefs = host.activity().getSharedPreferences("radio", Context.MODE_PRIVATE);
    }

    @Override public void onConnect(WebExtension.Port p) {
        if (p.sender.url == null || !p.sender.url.startsWith(Site.ORIGIN)) return;
        port = p;
        p.setDelegate(this);
        LinkService.onStopListening = () -> {
            try { send(port, new JSONObject().put("event", "stoplisten")); } catch (JSONException ignored) { }
        };
    }

    @Override public void onDisconnect(WebExtension.Port p) {
        if (port != p) return;
        port = null;
        host.keepScreenOn(false);
        LinkService.listening(false);
    }

    @Override public void onPortMessage(Object message, WebExtension.Port p) {
        if (p != port || !(message instanceof JSONObject)) return;
        JSONObject m = (JSONObject) message;
        int id = m.optInt("id");
        try {
            handle(p, id, m);
        } catch (JSONException | IllegalArgumentException e) {
            fail(p, id, "TypeError", e.getMessage());
        }
    }

    private void handle(WebExtension.Port p, int id, JSONObject m) throws JSONException {
        switch (m.getString("op")) {
            case "devices": {
                JSONArray known = new JSONArray();
                String address = prefs.getString("address", null);
                if (address != null) known.put(device(address, prefs.getString("name", null)));
                reply(p, id, known);
                break;
            }
            case "request": {
                // the page asks again, for any device, when the first list is cancelled; "Show all" does that here
                if (System.currentTimeMillis() - cancelled < 1000) {
                    fail(p, id, "NotFoundError", "cancelled");
                    break;
                }
                List<String> services = new ArrayList<>();
                JSONArray a = m.getJSONArray("services");
                for (int i = 0; i < a.length(); i++) services.add(a.getString(i));
                host.withBluetooth(() -> Chooser.show(host.activity(), services, (d, name) -> {
                    if (d == null) {
                        cancelled = System.currentTimeMillis();
                        fail(p, id, "NotFoundError", "cancelled");
                        return;
                    }
                    prefs.edit().putString("address", d.getAddress()).putString("name", name).apply();
                    try { reply(p, id, device(d.getAddress(), name)); } catch (JSONException ignored) { }
                }), () -> fail(p, id, "SecurityError", Lang.t("Bluetooth was not allowed")));
                break;
            }
            case "connect": {
                String address = m.getString("device");
                host.withBluetooth(() -> ble.connect(address, error -> {
                    if (error == null) LinkService.start(host.activity());
                    answer(p, id, error);
                }), () -> fail(p, id, "SecurityError", Lang.t("Bluetooth was not allowed")));
                break;
            }
            case "lang":
                Lang.set(host.activity(), m.getString("lang"));
                LinkService.refresh();
                break;
            case "listening":
                LinkService.listening(m.getBoolean("on"));
                reply(p, id, true);
                break;
            case "awake":
                host.keepScreenOn(m.getBoolean("on"));
                reply(p, id, true);
                break;
            case "disconnect":
                ble.disconnect();
                LinkService.stopSoon(host.activity());
                reply(p, id, true);
                break;
            case "find":
                if (ble.has(m.getString("service"), m.isNull("chr") ? null : m.getString("chr"))) reply(p, id, true);
                else fail(p, id, "NotFoundError", "the radio does not have that");
                break;
            case "notify":
                ble.notify(m.getString("service"), m.getString("chr"), error -> answer(p, id, error));
                break;
            case "write":
                ble.write(m.getString("service"), m.getString("chr"), Base64.decode(m.getString("data"), Base64.NO_WRAP),
                        m.getBoolean("response"), error -> answer(p, id, error));
                break;
            default:
                fail(p, id, "NotSupportedError", "not in the app");
        }
    }

    private static JSONObject device(String address, String name) throws JSONException {
        return new JSONObject().put("device", address).put("name", name);
    }

    private void answer(WebExtension.Port p, int id, String error) {
        if (error == null) reply(p, id, true); else fail(p, id, "NetworkError", error);
    }

    private void reply(WebExtension.Port p, int id, Object result) {
        try { send(p, new JSONObject().put("id", id).put("result", result)); } catch (JSONException ignored) { }
    }

    private void fail(WebExtension.Port p, int id, String name, String error) {
        try { send(p, new JSONObject().put("id", id).put("name", name).put("error", error)); } catch (JSONException ignored) { }
    }

    private void send(WebExtension.Port p, JSONObject m) {
        if (p != null && p == port) p.postMessage(m);   // a page since reloaded hears nothing of the old one's calls
    }

    @Override public void value(String device, String service, String chr, byte[] data) {
        try {
            send(port, new JSONObject().put("event", "value").put("device", device).put("service", service)
                    .put("chr", chr).put("data", Base64.encodeToString(data, Base64.NO_WRAP)));
        } catch (JSONException ignored) { }
    }

    @Override public void gone(String device) {
        try { send(port, new JSONObject().put("event", "gone").put("device", device)); } catch (JSONException ignored) { }
    }
}
