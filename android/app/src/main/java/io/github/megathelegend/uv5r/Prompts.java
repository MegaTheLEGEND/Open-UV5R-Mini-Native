package io.github.megathelegend.uv5r;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.EditText;

import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;

import java.util.ArrayList;
import java.util.List;

/** GeckoView draws no dialogs itself: without these, confirm(), select lists and file choosers do nothing. */
final class Prompts implements GeckoSession.PromptDelegate {
    private final Activity activity;
    private FilePrompt file;
    private GeckoResult<PromptResponse> fileResult;

    Prompts(Activity activity) {
        this.activity = activity;
    }

    @Override public GeckoResult<PromptResponse> onAlertPrompt(GeckoSession s, AlertPrompt p) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        new AlertDialog.Builder(activity).setMessage(p.message).setPositiveButton(Lang.t("OK"), null)
                .setOnDismissListener(d -> result.complete(p.dismiss())).show();
        return result;
    }

    @Override public GeckoResult<PromptResponse> onButtonPrompt(GeckoSession s, ButtonPrompt p) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        boolean[] ok = { false };
        new AlertDialog.Builder(activity).setMessage(p.message)
                .setPositiveButton(Lang.t("OK"), (d, w) -> ok[0] = true)
                .setNegativeButton(Lang.t("Cancel"), null)
                .setOnDismissListener(d -> result.complete(p.confirm(
                        ok[0] ? ButtonPrompt.Type.POSITIVE : ButtonPrompt.Type.NEGATIVE)))
                .show();
        return result;
    }

    @Override public GeckoResult<PromptResponse> onTextPrompt(GeckoSession s, TextPrompt p) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        EditText text = new EditText(activity);
        text.setText(p.defaultValue);
        boolean[] ok = { false };
        new AlertDialog.Builder(activity).setMessage(p.message).setView(text)
                .setPositiveButton(Lang.t("OK"), (d, w) -> ok[0] = true)
                .setNegativeButton(Lang.t("Cancel"), null)
                .setOnDismissListener(d -> result.complete(ok[0] ? p.confirm(text.getText().toString()) : p.dismiss()))
                .show();
        return result;
    }

    @Override public GeckoResult<PromptResponse> onChoicePrompt(GeckoSession s, ChoicePrompt p) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        List<ChoicePrompt.Choice> rows = new ArrayList<>();
        List<CharSequence> labels = new ArrayList<>();
        for (ChoicePrompt.Choice c : p.choices) {
            ChoicePrompt.Choice[] inside = c.items != null ? c.items : new ChoicePrompt.Choice[] { c };
            for (ChoicePrompt.Choice item : inside) {
                if (item.separator || item.disabled) continue;
                rows.add(item);
                labels.add(c.items != null ? c.label + ": " + item.label : item.label);
            }
        }
        CharSequence[] items = labels.toArray(new CharSequence[0]);
        String[] picked = { null };
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity);
        if (p.type == ChoicePrompt.Type.MULTIPLE) {
            boolean[] on = new boolean[items.length];
            for (int i = 0; i < on.length; i++) on[i] = rows.get(i).selected;
            boolean[] ok = { false };
            dialog.setMultiChoiceItems(items, on, (d, i, checked) -> on[i] = checked)
                    .setPositiveButton(Lang.t("OK"), (d, w) -> ok[0] = true)
                    .setOnDismissListener(d -> {
                        List<String> ids = new ArrayList<>();
                        for (int i = 0; i < on.length; i++) if (on[i]) ids.add(rows.get(i).id);
                        result.complete(ok[0] ? p.confirm(ids.toArray(new String[0])) : p.dismiss());
                    });
        } else {
            int now = -1;
            for (int i = 0; i < rows.size(); i++) if (rows.get(i).selected) now = i;
            dialog.setSingleChoiceItems(items, now, (d, i) -> {
                picked[0] = rows.get(i).id;
                d.dismiss();
            }).setOnDismissListener(d -> result.complete(picked[0] != null ? p.confirm(picked[0]) : p.dismiss()));
        }
        dialog.show();
        return result;
    }

    @Override public GeckoResult<PromptResponse> onFilePrompt(GeckoSession s, FilePrompt p) {
        fileChosen(null);
        file = p;
        fileResult = new GeckoResult<>();
        GeckoResult<PromptResponse> result = fileResult;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            activity.startActivityForResult(pick, MainActivity.FILE);
        } catch (ActivityNotFoundException e) {
            fileChosen(null);
        }
        return result;
    }

    void fileChosen(Uri uri) {
        if (file == null) return;
        fileResult.complete(uri == null ? file.dismiss() : file.confirm(activity, uri));
        file = null;
        fileResult = null;
    }
}
