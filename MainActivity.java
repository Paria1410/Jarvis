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
import android.os.Looper;
import android.os.Handler;
import android.provider.AlarmClock;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.graphics.Color;
import android.widget.PopupMenu;
import android.view.View;
import android.graphics.drawable.Drawable;
import android.graphics.Shader;
import android.graphics.RadialGradient;
import android.graphics.PixelFormat;
import android.graphics.Paint;
import android.graphics.ColorFilter;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final String[] MODELS = {"gemini-3.5-flash-lite", "gemini-3.1-flash-lite"};
    private static final int SPEECH = 1;

    private LinearLayout messages;
    private ScrollView scroll;
    private EditText input;
    private TextToSpeech tts;
    private SharedPreferences prefs;
    private final JSONArray history = new JSONArray();
    private String pendingName;
    private boolean busy;
    private String confirm;
    private SpeechRecognizer ear;
    private boolean handsFree = true;
    private boolean listening;
    private boolean resumed;
    private long awakeUntil;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable startEar = this::startEar;
    private final ArrayDeque<String> waiting = new ArrayDeque<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("jarvis", MODE_PRIVATE);
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) setMaleVoice();
        });

        getWindow().setStatusBarColor(Color.parseColor("#070B1F"));
        getWindow().setNavigationBarColor(Color.parseColor("#070B1F"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));
        root.setBackground(background());

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(8), dp(8), dp(8));
        header.setBackground(glass(24, "#2EFFFFFF", "#0FFFFFFF"));

        TextView title = new TextView(this);
        title.setText("J.A.R.V.I.S");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(0.2f);
        title.setTextColor(Color.parseColor("#7DF9FF"));
        title.setShadowLayer(20, 0, 0, Color.parseColor("#00E5FF"));
        title.setOnClickListener(v -> nextVoice());
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        TextView menu = new TextView(this);
        menu.setText("\u2630");
        menu.setTextSize(26);
        menu.setTextColor(Color.WHITE);
        menu.setGravity(Gravity.CENTER);
        menu.setContentDescription("Menu");
        menu.setOnClickListener(this::showMenu);
        header.addView(menu, new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(header);

        messages = new LinearLayout(this);
        messages.setOrientation(LinearLayout.VERTICAL);
        scroll = new ScrollView(this);
        scroll.addView(messages);
        LinearLayout.LayoutParams chatSize = new LinearLayout.LayoutParams(-1, 0, 1);
        chatSize.setMargins(0, dp(10), 0, dp(10));
        root.addView(scroll, chatSize);

        input = new EditText(this);
        input.setHint("Type a message");
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.parseColor("#A9B4D6"));
        input.setPadding(dp(20), dp(14), dp(20), dp(14));
        input.setBackground(glass(28, "#26FFFFFF", "#14FFFFFF"));
        LinearLayout.LayoutParams inputSize = new LinearLayout.LayoutParams(-1, -2);
        inputSize.setMargins(0, 0, 0, dp(10));
        root.addView(input, inputSize);

        LinearLayout buttons = new LinearLayout(this);
        addButton(buttons, "\u27A4 Send", "#8C00C6FF", "#8C0072FF", () -> {
            String text = input.getText().toString().trim();
            if (!text.isEmpty()) {
                input.setText("");
                handle(text);
            }
        });
        addButton(buttons, "\uD83C\uDFA4 Speak", "#8CF953C6", "#8C7B2FF7", this::listen);
        root.addView(buttons);
        setContentView(root);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 3);
        }

        show("Jarvis", "Ready. Say: Jarvis, open YouTube. Or: Jarvis, set alarm for 6:30 am. Say: Jarvis, stop listening, to switch off.");
    }

    // Android does not say which voices are male, so try known Google male voice names first.
    private void setMaleVoice() {
        tts.setLanguage(Locale.UK);
        tts.setPitch(1.0f);
        String saved = prefs.getString("voice", "");
        String[] male = {saved, "en-gb-x-rjs-local", "en-gb-x-gbd-local",
                "en-us-x-iom-local", "en-us-x-tpd-local", "en-in-x-ene-local"};
        for (String name : male) {
            for (Voice v : voices()) {
                if (v.getName().equals(name)) {
                    tts.setVoice(v);
                    return;
                }
            }
        }
        tts.setPitch(0.75f);
    }

    private List<Voice> voices() {
        List<Voice> list = new ArrayList<>();
        try {
            for (Voice v : tts.getVoices()) {
                if (v.getLocale().getLanguage().equals("en") && !v.isNetworkConnectionRequired()) list.add(v);
            }
        } catch (Exception e) {
            // Some speech engines cannot list their voices.
        }
        list.sort((a, b) -> a.getName().compareTo(b.getName()));
        return list;
    }

    private void nextVoice() {
        List<Voice> list = voices();
        if (list.isEmpty()) {
            say("No other voices were found on this phone.");
            return;
        }
        int next = 0;
        Voice current = tts.getVoice();
        for (int i = 0; current != null && i < list.size(); i++) {
            if (list.get(i).getName().equals(current.getName())) next = (i + 1) % list.size();
        }
        tts.setVoice(list.get(next));
        tts.setPitch(1.0f);
        prefs.edit().putString("voice", list.get(next).getName()).apply();
        say("Voice " + (next + 1) + " of " + list.size() + ". Hello, I am Jarvis.");
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable gradient(GradientDrawable.Orientation way, int radius, String... colors) {
        int[] values = new int[colors.length];
        for (int i = 0; i < colors.length; i++) values[i] = Color.parseColor(colors[i]);
        GradientDrawable d = new GradientDrawable(way, values);
        d.setCornerRadius(radius);
        return d;
    }

    private void addButton(LinearLayout row, String label, String from, String to, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setPadding(0, 0, 0, 0);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable look = gradient(GradientDrawable.Orientation.LEFT_RIGHT, dp(26), from, to);
        look.setStroke(dp(1), Color.parseColor("#66FFFFFF"));
        b.setBackground(look);
        b.setStateListAnimator(null);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(52), 1);
        size.setMargins(dp(4), 0, dp(4), 0);
        row.addView(b, size);
    }

    private GradientDrawable glass(int radius, String from, String to) {
        GradientDrawable d = gradient(GradientDrawable.Orientation.TL_BR, dp(radius), from, to);
        d.setStroke(dp(1), Color.parseColor("#55FFFFFF"));
        return d;
    }

    // A dark sky with soft coloured glows, so the glass panels have something to show through.
    private Drawable background() {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(Canvas canvas) {
                float w = getBounds().width();
                float h = getBounds().height();
                canvas.drawColor(Color.parseColor("#070B1F"));
                glow(canvas, w * 0.1f, h * 0.15f, w * 0.8f, "#7B2FF7");
                glow(canvas, w, h * 0.45f, w * 0.75f, "#00B4D8");
                glow(canvas, w * 0.15f, h * 0.85f, w * 0.85f, "#E0368C");
            }

            private void glow(Canvas canvas, float x, float y, float radius, String color) {
                if (radius <= 0) return;
                int c = Color.parseColor(color);
                paint.setShader(new RadialGradient(x, y, radius,
                        (c & 0x00FFFFFF) | 0xAA000000, c & 0x00FFFFFF, Shader.TileMode.CLAMP));
                canvas.drawCircle(x, y, radius, paint);
            }

            @Override public void setAlpha(int alpha) { }
            @Override public void setColorFilter(ColorFilter filter) { }
            @Override public int getOpacity() { return PixelFormat.OPAQUE; }
        };
    }

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, "Language");
        menu.getMenu().add(0, 2, 0, "API key");
        menu.getMenu().add(0, 3, 0, "Change voice");
        menu.getMenu().add(0, 4, 0, "Clear chat");
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) askLanguage();
            else if (item.getItemId() == 2) askKey();
            else if (item.getItemId() == 3) nextVoice();
            else {
                messages.removeAllViews();
                clearHistory();
            }
            return true;
        });
        menu.show();
    }

    private void clearHistory() {
        while (history.length() > 0) history.remove(0);
    }

    private void show(String who, String text) {
        boolean mine = who.equals("You");
        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextSize(17);
        bubble.setTextColor(Color.WHITE);
        bubble.setTextIsSelectable(true);
        bubble.setPadding(dp(16), dp(12), dp(16), dp(12));
        bubble.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 4 / 5);
        bubble.setBackground(mine
                ? glass(20, "#99A855F7", "#666D28D9")
                : glass(20, "#33FFFFFF", "#1AFFFFFF"));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
        size.gravity = mine ? Gravity.END : Gravity.START;
        size.setMargins(0, dp(6), 0, dp(6));
        messages.addView(bubble, size);
        scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
    }

    private void say(String text) {
        if (ear != null) ear.cancel();
        listening = false;
        restartEar(1500);
        Matcher tag = Pattern.compile("^\\s*\\[([a-zA-Z]{2,3}(-[a-zA-Z0-9]+)*)\\]\\s*").matcher(text);
        String language = "en";
        if (tag.find()) {
            language = tag.group(1);
            text = text.substring(tag.end());
        }
        show("Jarvis", text);
        if (language.startsWith("en")) {
            setMaleVoice();
        } else if (tts.setLanguage(Locale.forLanguageTag(language)) < TextToSpeech.LANG_AVAILABLE) {
            show("Jarvis", "(Your phone has no voice for this language. Add it in Text-to-speech settings.)");
            return;
        } else {
            tts.setPitch(0.8f);
        }
        tts.speak(text.replace("*", ""), TextToSpeech.QUEUE_FLUSH, null, "reply");
    }

    private void askLanguage() {
        String[] names = {"English", "Hindi", "Tamil", "Telugu", "Bengali", "Marathi", "Kannada", "Malayalam",
                "Gujarati", "Punjabi", "Urdu", "Spanish", "French", "German", "Arabic", "Russian", "Japanese", "Chinese"};
        String[] codes = {"en-IN", "hi-IN", "ta-IN", "te-IN", "bn-IN", "mr-IN", "kn-IN", "ml-IN",
                "gu-IN", "pa-IN", "ur-IN", "es-ES", "fr-FR", "de-DE", "ar-SA", "ru-RU", "ja-JP", "zh-CN"};
        new AlertDialog.Builder(this)
                .setTitle("I will listen in")
                .setItems(names, (d, which) -> {
                    prefs.edit().putString("lang", codes[which]).apply();
                    clearHistory();
                    if (ear != null) ear.cancel();
                    listening = false;
                    restartEar(500);
                    show("Jarvis", "Now listening in " + names[which] + ".");
                })
                .show();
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

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        restartEar(800);
    }

    @Override
    protected void onPause() {
        resumed = false;
        listening = false;
        main.removeCallbacks(startEar);
        if (ear != null) ear.cancel();
        super.onPause();
    }

    private void restartEar(long delay) {
        main.removeCallbacks(startEar);
        main.postDelayed(startEar, delay);
    }

    private void startEar() {
        if (!resumed || !handsFree || listening) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        // Do not listen while Jarvis is talking, or it will hear itself.
        if (tts.isSpeaking()) {
            restartEar(500);
            return;
        }
        if (ear == null) {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                handsFree = false;
                show("Jarvis", "Hands-free listening is not available on this phone.");
                return;
            }
            ear = SpeechRecognizer.createSpeechRecognizer(this);
            ear.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onResults(Bundle results) {
                    listening = false;
                    restartEar(500);
                    ArrayList<String> words = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (words != null && !words.isEmpty()) heard(words.get(0));
                }

                @Override
                public void onError(int error) {
                    listening = false;
                    restartEar(1000);
                }

                @Override public void onReadyForSpeech(Bundle params) { }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float level) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() { }
                @Override public void onPartialResults(Bundle partial) { }
                @Override public void onEvent(int type, Bundle params) { }
            });
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.getString("lang", "en-IN"));
        listening = true;
        ear.startListening(i);
    }

    private void heard(String text) {
        Matcher m = Pattern.compile("(\\bjarvis\\b|\\bjervis\\b|\\bjarves\\b|\\btravis\\b|जार्विस|জার্ভিস|ஜார்விஸ்|జార్విస్|ಜಾರ್ವಿಸ್|ജാർവിസ്|જાર્વિસ|ਜਾਰਵਿਸ|جاروس|جارفيس|Джарвис|ジャービス|贾维斯)[,.]?", Pattern.CASE_INSENSITIVE).matcher(text);
        String command;
        if (m.find()) {
            command = text.substring(m.end()).trim();
        } else if (System.currentTimeMillis() < awakeUntil) {
            command = text.trim();
        } else {
            return;
        }
        if (command.isEmpty()) {
            awakeUntil = System.currentTimeMillis() + 10000;
            say("Yes?");
            return;
        }
        awakeUntil = 0;
        if (command.equalsIgnoreCase("stop listening")) {
            handsFree = false;
            say("Hands free is off. Close and reopen me to turn it on.");
            return;
        }
        handle(command);
    }

    private void listen() {
        if (ear != null) ear.cancel();
        listening = false;
        main.removeCallbacks(startEar);
        tts.stop();
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.getString("lang", "en-IN"));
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
        if (!runCommand(text)) chat(text);
    }

    private boolean runCommand(String text) {
        String t = text.toLowerCase(Locale.ROOT).trim().replaceAll("[.!?]+$", "");
        if (t.startsWith("open ")) {
            openApp(t.substring(5).trim());
        } else if (t.startsWith("call ")) {
            call(t.substring(5).trim());
        } else if (t.contains("wake me") || (t.contains("alarm") && t.matches(".*(\\b(set|create|put|add)\\b|\\d).*"))) {
            setAlarm(t);
        } else {
            return false;
        }
        return true;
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
        say(confirm != null ? confirm : "Opening " + name);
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
                say(confirm != null ? confirm : "Calling " + c.getString(0) + ". Tap the call button.");
                dial(c.getString(1));
            } else {
                say("I could not find " + who + " in your contacts.");
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code == 3) {
            restartEar(500);
        } else if (code == 2 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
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
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true);
        try {
            startActivity(i);
            say(confirm != null ? confirm : String.format(Locale.ROOT, "Setting an alarm for %02d:%02d", hour, minute));
        } catch (Exception e) {
            say("I could not set the alarm: " + e.getClass().getSimpleName());
        }
    }

    private void chat(String text) {
        String key = prefs.getString("key", "");
        if (key.isEmpty()) {
            say("Open the menu, tap API key, and paste your Gemini key first.");
            return;
        }
        if (busy) {
            waiting.add(text);
            show("Jarvis", "I will answer that next.");
            return;
        }
        busy = true;
        final JSONObject mine;
        final String body;
        try {
            mine = turn("user", text);
            history.put(mine);
            JSONObject system = new JSONObject().put("parts", new JSONArray().put(new JSONObject()
                    .put("text", "You are Jarvis, a voice assistant in an Android app. Answer briefly in plain text. The app can only chat, open apps, open the dialer for calls, and set alarms. You cannot control smart home devices, so never offer to. Start each reply with its language tag in square brackets, such as [en-IN] or [hi-IN]. But if the user asks in any language to open an app, call someone or set an alarm, reply with a first line in English, without a tag: CMD: open <app name>, CMD: call <contact name or number>, or CMD: set alarm for <h:mm am or pm>. Then add a second line: a language tag and a short confirmation in the reply language. " + languageRule())));
            body = new JSONObject().put("system_instruction", system).put("contents", history).toString();
        } catch (Exception e) {
            busy = false;
            say("Something went wrong.");
            return;
        }
        show("Jarvis", "Thinking...");
        final TextView thinking = (TextView) messages.getChildAt(messages.getChildCount() - 1);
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
                messages.removeView(thinking);
                try {
                    if (r != null && !r.isEmpty()) {
                        history.put(turn("model", r));
                        while (history.length() > 20) history.remove(0);
                        String[] lines = r.split("\\n", 2);
                        boolean done = false;
                        if (lines[0].startsWith("CMD:")) {
                            confirm = lines.length > 1 ? lines[1].trim() : null;
                            done = runCommand(lines[0].substring(4).trim());
                            confirm = null;
                        }
                        if (!done) {
                            String code = prefs.getString("lang", "en-IN");
                            say(r.startsWith("[") || code.startsWith("en") ? r : "[" + code + "] " + r);
                        }
                    } else {
                        history.remove(history.length() - 1);
                        say(err != null ? "Sorry, I could not answer: " + err + ". Please try again."
                                : "I got an empty answer. Please ask again.");
                    }
                } catch (Exception e) {
                    say("Something went wrong.");
                }
                if (!waiting.isEmpty()) chat(waiting.poll());
            });
        }).start();
    }

    private String languageRule() {
        String code = prefs.getString("lang", "en-IN");
        if (code.startsWith("en")) return "Reply fluently in the language the user uses.";
        String name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH);
        return "The user chose " + name + ". Always reply fluently in natural " + name
                + ", written in its own script, and start the reply with [" + code + "].";
    }

    private JSONObject turn(String role, String text) throws Exception {
        return new JSONObject().put("role", role)
                .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private String ask(String key, String body) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                return request(MODELS[attempt % MODELS.length], key, body);
            } catch (SocketTimeoutException e) {
                last = new Exception("the server is too slow");
            } catch (UnknownHostException e) {
                throw new Exception("no internet connection");
            } catch (IOException e) {
                last = new Exception("network problem");
            } catch (Exception e) {
                last = e;
            }
            Thread.sleep(1000);
        }
        throw last;
    }

    private String request(String model, String key, String body) throws Exception {
        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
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
        main.removeCallbacks(startEar);
        if (ear != null) ear.destroy();
        tts.shutdown();
        super.onDestroy();
    }
}
