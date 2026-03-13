package plugin;

import android.content.Context;
import android.widget.Toast;

public class HelloFromDex {
    public static void run(Context ctx) {
        Toast.makeText(ctx, "Hello From Dex", Toast.LENGTH_LONG).show();
    }
}
