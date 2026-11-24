package com.legion.orion.rebuild.sample;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;

public final class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView label = new TextView(this);
        label.setGravity(Gravity.CENTER);
        label.setText("Built on this phone");
        label.setTextSize(26);
        label.setBackgroundColor(Color.rgb(16, 21, 29));
        label.setTextColor(Color.rgb(138, 240, 205));
        setContentView(label);
    }
}
