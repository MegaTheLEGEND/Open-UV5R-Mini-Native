package io.github.megathelegend.uv5r;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/** The app's own words (native/lang/strings.json), in the page's language; the phone's until a page has said. */
final class Lang {
    private static JSONObject all, words;
    private static String code;

    static synchronized void load(Context context) {
        if (all == null) {
            try (InputStream in = context.getAssets().open("strings.json")) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
                all = new JSONObject(out.toString("UTF-8"));
            } catch (IOException | JSONException e) {
                all = new JSONObject();   // English
            }
        }
        pick(context.getSharedPreferences("radio", Context.MODE_PRIVATE).getString("lang", Locale.getDefault().getLanguage()));
    }

    /** The page's language, kept for when there is no page (the notification, an update's answer). */
    static synchronized void set(Context context, String language) {
        context.getSharedPreferences("radio", Context.MODE_PRIVATE).edit().putString("lang", language).apply();
        pick(language);
    }

    private static void pick(String language) {
        code = language;
        words = all == null ? null : all.optJSONObject(code);
    }

    static synchronized String t(String english, Object... values) {
        String out = words == null ? english : words.optString(english, english);
        for (int i = 0; i < values.length; i++) out = out.replace("{" + i + "}", String.valueOf(values[i]));
        return out;
    }
}
