package com.autonion.test.notes;

import android.app.Activity;
import android.os.Bundle;
import android.widget.EditText;

/** A separate package for exercising the actual Android app switch. */
public class NotesActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        EditText field = new EditText(this);
        field.setId(android.R.id.input);
        field.setHint("Note body");
        setContentView(field);
    }
}
