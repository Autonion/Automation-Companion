package com.autonion.automationcompanion;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.view.inputmethod.SurroundingText;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Runs standalone in the test APK, without dependencies supplied by the target app. */
public class RecorderFixtureActivity extends Activity {
    private int taps;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Start nodes relaunch with a plain launcher intent. Keep the configured fixture
        // screen available to that launch, including its deliberate duplicate or missing target.
        SharedPreferences config = getSharedPreferences("fixture", MODE_PRIVATE);
        if (getIntent().hasExtra("count")) {
            config.edit().putInt("count", getIntent().getIntExtra("count", 1))
                    .putBoolean("secure", getIntent().getBooleanExtra("secure", false)).commit();
        }
        if (config.getBoolean("secure", false)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        TextView counter = new TextView(this);
        if (config.getInt("count", 1) == -2) {
            setContentView(layout);
            addControl(layout, "Home", () -> {
                layout.removeAllViews();
                addControl(layout, "Search", () -> showSearch(layout));
            });
            return;
        }
        counter.setText("Taps 0");
        if (config.getInt("count", 1) == -1) {
            for (String name : new String[]{"Guru Rao", "Guru Kumar", "Open recent conversation", "Fixture self chat"}) {
                Button chat = new Button(this);
                chat.setAllCaps(false);
                chat.setText(name);
                chat.setOnClickListener(v -> showMessageField(layout, counter,
                        name.equals("Open recent conversation") ? "Guru Rao" : name));
                layout.addView(chat);
            }
            layout.addView(counter);
            setContentView(layout);
            return;
        }
        for (int i = 0; i < config.getInt("count", 1); i++) {
            Button button = new Button(this);
            button.setText("Bookmarks");
            button.setStateListAnimator(null);
            button.setElevation(0);
            button.setBackgroundColor(Color.rgb(32, 70, 104));
            button.setTextColor(Color.WHITE);
            button.setOnClickListener(view -> counter.setText("Taps " + ++taps));
            layout.addView(button, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 128));
        }
        layout.addView(counter);
        setContentView(layout);
    }

    private void addControl(LinearLayout layout, String name, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(name);
        button.setOnClickListener(v -> action.run());
        layout.addView(button);
    }

    private void showSearch(LinearLayout layout) {
        layout.removeAllViews();
        EditText field = new EditText(this);
        field.setId(android.R.id.input);
        field.setHint("Search");
        field.setSingleLine();
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        layout.addView(field);
        field.requestFocus();
        field.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH || !"one piece song".contentEquals(field.getText())) return false;
            layout.removeAllViews();
            for (String title : new String[] {"One Piece - Opening Theme", "One Piece - Instrumental"}) {
                addControl(layout, title, () -> {
                    layout.removeAllViews();
                    TextView playing = new TextView(this);
                    playing.setText("Playing " + title);
                    layout.addView(playing);
                });
            }
            return true;
        });
    }

    private void showMessageField(LinearLayout layout, TextView counter, String name) {
        layout.removeAllViews();
        TextView title = new TextView(this);
        title.setId(android.R.id.title);
        title.setText(name);
        layout.addView(title);
        layout.setFocusableInTouchMode(true);
        layout.requestFocus();
        EditText field = new EditText(this) {
            @Override public InputConnection onCreateInputConnection(EditorInfo attributes) {
                InputConnection base = super.onCreateInputConnection(attributes);
                if (base == null || !name.equals("Fixture self chat")) return base;
                return new InputConnectionWrapper(base, false) {
                    @Override public SurroundingText getSurroundingText(int before, int after, int flags) {
                        if (taps == 0) return super.getSurroundingText(before, after, flags);
                        // Reproduce both editor responses previously logged as UNAVAILABLE after Send.
                        if (taps % 2 == 1 || "Message".contentEquals(getText())) return null;
                        SurroundingText sample = super.getSurroundingText(before, after, flags);
                        return sample == null ? null : new SurroundingText(sample.getText(),
                                sample.getSelectionStart(), sample.getSelectionEnd(), -1);
                    }
                };
            }

            @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                if (name.equals("Fixture self chat") && getText().length() == 0) {
                    info.setHintText(null);
                    info.setShowingHintText(false);
                    // Real input remains empty even with a caret and an unmarked spoken prompt.
                    info.setText("Message");
                    if (isFocused() && taps > 0 && taps % 2 == 0) info.setTextSelection(0, 0);
                }
            }

            @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
                // Simulate an editor that acknowledges SET_TEXT but drops it until it has focus.
                if (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT &&
                        (!isFocused() || name.equals("Guru Kumar"))) return true;
                return super.performAccessibilityAction(action, arguments);
            }
        };
        field.setId(android.R.id.input);
        field.setHint("Message input");
        layout.addView(field);
        Button send = new Button(this);
        send.setText("Send");
        send.setOnClickListener(v -> {
            if ("L".contentEquals(field.getText())) counter.setText("Taps " + ++taps);
            field.setText("");
        });
        layout.addView(send);
        if (name.equals("Fixture self chat")) {
            Button restore = new Button(this);
            restore.setAllCaps(false);
            restore.setText("Restore an unsent draft");
            restore.setOnClickListener(v -> {
                // Identical accessibility text to the placeholder, but now it is a real draft.
                field.setText("Message");
                field.setSelection(0);
                layout.requestFocus();
            });
            layout.addView(restore);
        }
        layout.addView(counter);
    }
}
