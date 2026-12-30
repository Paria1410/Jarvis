package com.example.jarvis;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.AlarmClock;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final String MODEL = "gemini-3.8-flash";
    private static final int SPEECH = 1;

    private TextView log;
    private ScrollView scroll;
    private EditText input;
    private TextToSpeech tts;
    private SharedPreferences prefs;
    private final JSONArray history = new JSONArray();
    private String pendingName;
    private boolean busy;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("jarvis", MODE_PRIVATE);
        tts = new TextToSpeech(this, status -> { });

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 64, 32, 32);

        log = new TextView(this);
        log.setTextSize(18);
        scroll = new ScrollView(this);
        scroll.addView(log);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        input = new EditText(this);
        input.setHint("Type a message");
        root.addView(input);

        addButton(root, "Send", () -> {
            String text = input.getText().toString().trim();
            if (!text.isEmpty()) {
                input.setText("");
                handle(text);
            }
        });
        addButton(root, "Speak", this::listen);
        addButton(root, "API key", this::askKey);
        setContentView(root);

        show("Jarvis", "Ready. Try: open YouTube, call Mom, set alarm for 6:30 am, or ask me anything.");
    }

    private void addButton(LinearLayout root, String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> action.run());
        root.addView(b);
    }

    private void show(String who, String text) {
        log.append(who + ": " + text + "\n\n");
        scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
    }

    private void say(String text) {
        show("Jarvis", text);
        tts.speak(text.replace("*", ""), TextToSpeech.QUEUE_FLUSH, null, "reply");
    }

    private void askKey() {
        EditText box = new EditText(this);
        box.setHint("Paste your Gemini API key");
        new AlertDialog.Builder(this)
                .setTitle("API key")
                .setView(box)
                .setPositiveButton("Save", (d, w) ->
                        prefs.edit().putString("key", box.getText().toString().trim()).apply())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void listen() {
        tts.stop();
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        try {
            startActivityForResult(i, SPEECH);
        } catch (Exception e) {
            say("Speech input is not available on this phone.");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SPEECH && result == RESULT_OK && data != null) {
            ArrayList<String> words = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (words != null && !words.isEmpty()) handle(words.get(0));
        }
    }

    private void handle(String text) {
        show("You", text);
        String t = text.toLowerCase(Locale.ROOT).trim().replaceAll("[.!?]+$", "");
        if (t.startsWith("open ")) {
            openApp(t.substring(5).trim());
        } else if (t.startsWith("call ")) {
            call(t.substring(5).trim());
        } else if (t.startsWith("set alarm") || t.startsWith("set an alarm") || t.startsWith("wake me")) {
            setAlarm(t);
        } else {
            chat(text);
        }
    }

    private void openApp(String name) {
        PackageManager pm = getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        String exact = null;
        String partial = null;
        for (ResolveInfo app : pm.queryIntentActivities(query, 0)) {
            String label = app.loadLabel(pm).toString().toLowerCase(Locale.ROOT);
            if (label.equals(name)) exact = app.activityInfo.packageName;
            else if (label.contains(name)) partial = app.activityInfo.packageName;
        }
        String pkg = exact != null ? exact : partial;
        Intent launch = pkg == null ? null : pm.getLaunchIntentForPackage(pkg);
        if (launch == null) {
            say("I could not find an app called " + name);
            return;
        }
        say("Opening " + name);
        startActivity(launch);
    }

    private void call(String who) {
        if (who.matches("[0-9+ ()-]+")) {
            dial(who);
            return;
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingName = who;
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 2);
            return;
        }
        Uri uri = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(who));
        try (Cursor c = getContentResolver().query(uri,
                new String[]{Phone.DISPLAY_NAME, Phone.NUMBER}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                say("Calling " + c.getString(0) + ". Tap the call button.");
                dial(c.getString(1));
            } else {
                say("I could not find " + who + " in your contacts.");
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code == 2 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            call(pendingName);
        } else if (code == 2) {
            say("I need contacts permission to call people by name.");
        }
    }

    private void dial(String number) {
        startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))));
    }

    private void setAlarm(String t) {
        Matcher m = Pattern.compile("(\\d{1,2})[:. ]?(\\d{2})?\\s*(a\\.?m|p\\.?m)?").matcher(t);
        if (!m.find()) {
            say("Tell me a time, like: set alarm for 6:30 am");
            return;
        }
        int hour = Integer.parseInt(m.group(1));
        int minute = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        String half = m.group(3);
        if (half != null) {
            hour = hour % 12 + (half.startsWith("p") ? 12 : 0);
        }
        if (hour > 23 || minute > 59) {
            say("That time does not look right.");
            return;
        }
        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute);
        try {
            startActivity(i);
            say(String.format(Locale.ROOT, "Setting an alarm for %02d:%02d", hour, minute));
        } catch (Exception e) {
            say("I could not open your clock app.");
        }
    }

    private void chat(String text) {
        String key = prefs.getString("key", "");
        if (key.isEmpty()) {
            say("Tap API key and paste your Gemini key first.");
            return;
        }
        if (busy) {
            say("Still thinking. Please wait.");
            return;
        }
        busy = true;
        final JSONObject mine;
        final String body;
        try {
            mine = turn("user", text);
            history.put(mine);
            JSONObject system = new JSONObject().put("parts", new JSONArray().put(new JSONObject()
                    .put("text", "You are Jarvis, a helpful voice assistant. Answer briefly in plain text.")));
            body = new JSONObject().put("system_instruction", system).put("contents", history).toString();
        } catch (Exception e) {
            busy = false;
            say("Something went wrong.");
            return;
        }
        new Thread(() -> {
            String reply = null;
            String error = null;
            try {
                reply = ask(key, body);
            } catch (Exception e) {
                error = e.getMessage();
            }
            final String r = reply;
            final String err = error;
            runOnUiThread(() -> {
                busy = false;
                try {
                    if (r != null) {
                        history.put(turn("model", r));
                        while (history.length() > 20) history.remove(0);
                        say(r);
                    } else {
                        history.remove(history.length() - 1);
                        say("Error: " + err);
                    }
                } catch (Exception e) {
                    say("Something went wrong.");
                }
            });
        }).start();
    }

    private JSONObject turn(String role, String text) throws Exception {
        return new JSONObject().put("role", role)
                .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private String ask(String key, String body) throws Exception {
        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("x-goog-api-key", key);
        c.setDoOutput(true);
        try (OutputStream out = c.getOutputStream()) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        String response = "";
        if (in != null) {
            try (Scanner s = new Scanner(in, "UTF-8").useDelimiter("\\A")) {
                if (s.hasNext()) response = s.next();
            }
        }
        if (code >= 400) {
            throw new Exception("server code " + code + (code == 429 ? " (free limit reached, try later)" : ""));
        }
        JSONArray parts = new JSONObject(response).getJSONArray("candidates")
                .getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.getJSONObject(i);
            if (!p.optBoolean("thought")) sb.append(p.optString("text"));
        }
        return sb.toString().trim();
    }

    @Override
    protected void onDestroy() {
        tts.shutdown();
        super.onDestroy();
    }
}
