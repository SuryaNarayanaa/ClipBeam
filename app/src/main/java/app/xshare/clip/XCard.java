package app.xshare.clip;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.StaticLayout;
import android.text.TextPaint;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** A single, opaque PNG. Measure with the same layouts we draw, including RTL and emoji. */
final class XCard {
    static final String FILE_NAME = "x-post.png";
    private static final int WIDTH = 1080;
    private static final int PAD = 64;

    private XCard() {}

    static BeamEngine.ShareReady render(FastExtractor.XText post, File batch) throws IOException {
        // Keep peak bitmap allocation below 32 MiB. Never ellipsize an oversized post.
        for (int size = 48; size >= 24; size -= 4) {
            StaticLayout name = layout(post.name(), size, 0xff102134, true);
            StaticLayout handle = layout("@" + post.handle(), size * 3 / 4, 0xff156798, false);
            StaticLayout body = layout(post.body(), size, 0xff102134, false);
            StaticLayout date = post.timestamp() == null ? null
                    : layout(timestamp(post.timestamp()), size * 2 / 3, 0xff526373, false);
            int bodyTop = PAD + name.getHeight() + handle.getHeight() + 40;
            int bottom = bodyTop + body.getHeight();
            int height = bottom + PAD + (date == null ? 0 : 40 + date.getHeight());
            if (height > 7680) continue;

            Bitmap bitmap = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888);
            File file = new File(batch, FILE_NAME);
            try (FileOutputStream output = new FileOutputStream(file)) {
                Canvas canvas = new Canvas(bitmap);
                canvas.drawColor(0xfff8fafc);
                draw(canvas, name, PAD);
                draw(canvas, handle, PAD + name.getHeight());
                draw(canvas, body, bodyTop);
                if (date != null) draw(canvas, date, bottom + 40);
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    throw new IOException("Could not encode post image");
                }
            } finally {
                bitmap.recycle();
            }
            return new BeamEngine.ShareReady(file, file, null, "X · @" + post.handle(),
                    "image", "image/png", "png");
        }
        throw new IOException("Post too long for one readable card");
    }

    private static String timestamp(String raw) {
        try {
            return OffsetDateTime.parse(raw).format(DateTimeFormatter.ofPattern("d MMM uuuu · HH:mm O", Locale.US));
        } catch (DateTimeParseException ignored) {
            return raw;
        }
    }

    private static StaticLayout layout(String text, int size, int color, boolean bold) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(size);
        paint.setColor(color);
        if (bold) paint.setTypeface(Typeface.DEFAULT_BOLD);
        StaticLayout.Builder builder = StaticLayout.Builder.obtain(text, 0, text.length(), paint, WIDTH - 2 * PAD)
                .setBreakStrategy(StaticLayout.BREAK_STRATEGY_SIMPLE)
                .setLineSpacing(0, 1.08f);
        if (android.os.Build.VERSION.SDK_INT >= 28) builder.setUseLineSpacingFromFallbacks(true);
        return builder.build();
    }

    private static void draw(Canvas canvas, StaticLayout layout, int top) {
        canvas.save();
        canvas.translate(PAD, top);
        layout.draw(canvas);
        canvas.restore();
    }
}
