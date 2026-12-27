package com.autonion.automationcompanion;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.MotionEvent;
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
    private int searches;
    private boolean hidden;

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("fixtureTaps", taps);
        state.putBoolean("fixtureHidden", hidden);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Start nodes relaunch with a plain launcher intent. Keep the configured fixture
        // screen available to that launch, including its deliberate duplicate or missing target.
        SharedPreferences config = getSharedPreferences("fixture", MODE_PRIVATE);
        if (getIntent().hasExtra("count")) {
            config.edit().putInt("count", getIntent().getIntExtra("count", 1))
                    .putBoolean("startInSearch", getIntent().getBooleanExtra("startInSearch", false))
                    .putBoolean("hideSelectedResult", getIntent().getBooleanExtra("hideSelectedResult", false))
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
        if (config.getInt("count", 1) == -4) {
            setContentView(layout);
            if (config.getBoolean("startInSearch", false)) {
                showSearch(layout, "");
            } else {
                addControl(layout, "Voice search", () -> counter.setText("Voice search opened"));
                addControl(layout, "Search", () -> {
                    counter.setText("Opened search " + ++taps);
                    layout.postDelayed(() -> showSearch(layout, ""), 1700);
                });
                layout.addView(counter);
            }
            return;
        }
        if (config.getInt("count", 1) == -3) {
            if (getIntent().hasExtra("quote")) config.edit().putString("quote", getIntent().getStringExtra("quote")).commit();
            EditText field = new EditText(this);
            field.setId(android.R.id.input);
            field.setSingleLine();
            field.setHint("Search");
            field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            field.setOnEditorActionListener((v, action, event) -> {
                if (!"today's quote".contentEquals(field.getText())) return false;
                layout.removeAllViews();
                TextView quote = new TextView(this);
                quote.setId(android.R.id.text1);
                quote.setText(config.getString("quote", ""));
                if ("A different quote".equals(quote.getText())) {
                    layout.postDelayed(() -> layout.addView(quote), 1800);
                } else {
                    layout.addView(quote);
                }
                return true;
            });
            layout.addView(field);
            setContentView(layout);
            return;
        }
        if (config.getInt("count", 1) == -2) {
            if (getIntent().hasExtra("newToolbar")) config.edit().putBoolean("newToolbar", getIntent().getBooleanExtra("newToolbar", false)).commit();
            setContentView(layout);
            addControl(layout, "Home", () -> {
                layout.removeAllViews();
                LinearLayout toolbar = layout;
                if (config.getBoolean("newToolbar", false)) {
                    toolbar = new LinearLayout(this);
                    toolbar.setId(android.R.id.custom);
                    layout.addView(toolbar);
                    addControl(toolbar, "Voice search", () -> {});
                }
                addControl(toolbar, "Search", () -> showSearch(layout, ""));
            });
            return;
        }
        counter.setText("Taps 0");
        boolean folding = config.getInt("count", 1) == -81;
        if (config.getInt("count", 1) == -80 || folding) {
            addBookmark(layout, counter);
            android.view.View bookmark = layout.getChildAt(0);
            if (folding) {
                // Same image, disjoint hit boxes on the two displays. A stale tap cannot pass.
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(420, 128);
                params.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                bookmark.setLayoutParams(params);
                if (state != null) {
                    taps = state.getInt("fixtureTaps");
                    hidden = state.getBoolean("fixtureHidden");
                    counter.setText("Taps " + taps);
                    if (hidden) bookmark.setVisibility(android.view.View.INVISIBLE);
                }
            }
            addControl(layout, "Hide cover", () -> { hidden = true; bookmark.setVisibility(android.view.View.INVISIBLE); });
            addControl(layout, "Show cover", () -> { hidden = false; bookmark.setVisibility(android.view.View.VISIBLE); });
            layout.addView(counter);
            setContentView(layout);
            return;
        }
        if (config.getInt("count", 1) == -7) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            for (String label : new String[]{"Home", "Search", "Voice search", "Opening", "Instrumental",
                    "Track 3", "Bookmarks", "Alex Work", "Alex Gym", "Send"}) {
                addControl(layout, label, () -> counter.setText("Taps " + ++taps));
            }
            if (getIntent().getBooleanExtra("sameTitle", false)) {
                ((Button) layout.getChildAt(3)).setBackgroundColor(Color.RED);
                ((Button) layout.getChildAt(4)).setText("Opening");
            }
            addControl(layout, "Reorder", () -> {
                Button a = (Button) layout.getChildAt(3);
                Button b = (Button) layout.getChildAt(4);
                CharSequence previous = a.getText();
                a.setText(b.getText());
                b.setText(previous);
            });
            EditText input = new EditText(this);
            input.setHint("Search");
            input.setSingleLine();
            if (getIntent().getBooleanExtra("filled", false)) input.setText("Synthetic existing draft");
            layout.addView(input);
            layout.addView(counter);
            setContentView(layout);
            return;
        }
        if (config.getInt("count", 1) == -6) {
            android.widget.ScrollView list = new android.widget.ScrollView(this);
            LinearLayout rows = new LinearLayout(this);
            rows.setOrientation(LinearLayout.VERTICAL);
            int screen = getResources().getDisplayMetrics().heightPixels;
            rows.addView(new android.view.View(this), -1, screen / 3);
            addBookmark(rows, counter);
            rows.addView(new android.view.View(this), -1, screen * 2);
            list.addView(rows);
            addControl(layout, "Move list", () -> list.scrollBy(0, screen / 8));
            addControl(layout, "Hide bookmark", () -> list.scrollTo(0, screen));
            layout.addView(counter);
            layout.addView(list);
            setContentView(layout);
            return;
        }
        if (config.getInt("count", 1) == -5) {
            showSwipeFixture(layout, counter, 2, true);
            return;
        }
        if (getIntent().hasExtra("revealAfterSwipes")) {
            showSwipeFixture(layout, counter, getIntent().getIntExtra("revealAfterSwipes", 0), false);
            return;
        }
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
            addBookmark(layout, counter);
        }
        layout.addView(counter);
        setContentView(layout);
    }

    private void addBookmark(LinearLayout layout, TextView counter) {
        Button button = new Button(this);
        button.setText("Bookmarks");
        button.setStateListAnimator(null);
        button.setElevation(0);
        // Image tests compare this target across keyboard-focus and touch-mode launches.
        if (android.os.Build.VERSION.SDK_INT >= 26) button.setDefaultFocusHighlightEnabled(false);
        button.setBackgroundColor(Color.rgb(32, 70, 104));
        button.setTextColor(Color.WHITE);
        button.setOnClickListener(view -> counter.setText("Taps " + ++taps));
        layout.addView(button, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 128));
    }

    private void addControl(LinearLayout layout, String name, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(name);
        button.setOnClickListener(v -> action.run());
        layout.addView(button);
    }

    private void showSwipeFixture(LinearLayout layout, TextView counter, int revealAfter, boolean scrollDown) {
        TextView swipeCounter = new TextView(this);
        swipeCounter.setText("Swipes 0");
        layout.addView(swipeCounter);
        layout.addView(counter);
        Runnable reveal = () -> addBookmark(layout, counter);
        if (revealAfter == 0) reveal.run();
        layout.setOnTouchListener(new android.view.View.OnTouchListener() {
            private float startY;
            private int swipes;
            private long firstSwipe;
            @Override public boolean onTouch(android.view.View view, MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) startY = event.getY();
                float dy = event.getY() - startY;
                if (event.getActionMasked() == MotionEvent.ACTION_UP && (scrollDown ? dy : -dy) > 80) {
                    swipeCounter.setText("Swipes " + ++swipes);
                    if (swipes == 1) firstSwipe = event.getDownTime();
                    if (swipes == revealAfter) {
                        reveal.run();
                        if (scrollDown) {
                            swipeCounter.append(" interval " + (event.getDownTime() - firstSwipe));
                            // Keep moving well past the old four-frame confirmation window.
                            android.view.View target = layout.getChildAt(layout.getChildCount() - 1);
                            long start = android.os.SystemClock.uptimeMillis();
                            target.setOnClickListener(v -> counter.setText("Tapped while scrolling"));
                            target.postOnAnimation(new Runnable() {
                                @Override public void run() {
                                    float t = Math.min(1f, (android.os.SystemClock.uptimeMillis() - start) / 2000f);
                                    target.setTranslationY(layout.getHeight() * 0.35f * t);
                                    if (t < 1f) target.postOnAnimation(this);
                                    else target.setOnClickListener(v -> counter.setText("Taps " + ++taps));
                                }
                            });
                        }
                    }
                }
                return true;
            }
        });
        setContentView(layout);
    }

    private void showSearch(LinearLayout layout, String previous) {
        layout.removeAllViews();
        EditText field = new EditText(this);
        field.setId(android.R.id.input);
        SharedPreferences config = getSharedPreferences("fixture", MODE_PRIVATE);
        field.setHint(config.getInt("count", 1) == -4 && !config.getBoolean("startInSearch", false) ? "Search this catalog" : "Search");
        field.setText(previous);
        field.setSingleLine();
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        layout.addView(field);
        field.requestFocus();
        field.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            String query = field.getText().toString();
            searches++;
            getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(field.getWindowToken(), 0);
            layout.removeAllViews();
            Button reopen = new Button(this);
            reopen.setText(query);
            reopen.setContentDescription("Edit search");
            reopen.setOnClickListener(view -> showSearch(layout, query));
            layout.addView(reopen);
            if (!"one piece song".equals(query)) {
                TextView result = new TextView(this);
                result.setText("Submitted " + query + " (" + searches + ")" +
                        (getSharedPreferences("fixture", MODE_PRIVATE).getInt("count", 1) == -4 ? ", open taps " + taps : ""));
                layout.addView(result);
                return true;
            }
            for (String title : new String[] {"One Piece - Opening Theme", "One Piece - Instrumental"}) {
                if (title.endsWith("Instrumental") && getSharedPreferences("fixture", MODE_PRIVATE).getBoolean("hideSelectedResult", false)) continue;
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
