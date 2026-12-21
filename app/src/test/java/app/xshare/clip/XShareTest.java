package app.xshare.clip;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.getField;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Looper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, shadows = XShareTest.Fixture.class, instrumentedPackages = "app.xshare.clip")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class XShareTest {
    @Implements(value = ClipSource.class, isInAndroidSdk = false)
    public static class Fixture {
        static final AtomicInteger requests = new AtomicInteger();

        @Implementation
        protected static HttpURLConnection open(URI uri, int connect, int read) throws Exception {
            boolean photo = "pbs.twimg.com".equals(uri.getHost()) || "i.redd.it".equals(uri.getHost());
            byte[] bytes;
            if (photo) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                Bitmap image = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
                image.compress(Bitmap.CompressFormat.PNG, 100, out);
                image.recycle();
                bytes = out.toByteArray();
            } else {
                if (!"cdn.syndication.twimg.com".equals(uri.getHost())) throw new java.io.IOException();
                requests.incrementAndGet();
                String json = uri.getQuery().startsWith("id=456&") ? """
                    {"__typename":"Tweet","id_str":"456","user":{"name":"Ana","screen_name":"ana"},
                     "text":"Caption","mediaDetails":[{"type":"photo","media_url_https":"https://pbs.twimg.com/media/photo.png"}]}
                    """ : """
                    {"__typename":"Tweet","id_str":"123","user":{"name":"Ana","screen_name":"ana"},
                     "text":"Hello 🌍\\nمرحبا %s","created_at":"2025-01-01T14:15:00.000Z"}
                    """.formatted("東京 café ".repeat(90));
                bytes = json.getBytes(StandardCharsets.UTF_8);
            }
            return new HttpURLConnection(uri.toURL()) {
                public void disconnect() {}
                public boolean usingProxy() { return false; }
                public void connect() {}
                public int getResponseCode() { return 200; }
                public String getContentType() { return photo ? "image/png" : "application/json"; }
                public long getContentLengthLong() { return bytes.length; }
                public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
            };
        }
    }

    private Intent incoming() {
        return new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "https://twitter.com/ana/status/123?s=20");
    }

    private Intent outgoing(MainActivity activity) throws Exception {
        for (int i = 0; i < 500; i++) {
            shadowOf(Looper.getMainLooper()).idle();
            Intent intent = shadowOf(activity).getNextStartedActivity();
            if (intent != null) return intent;
            Thread.sleep(20);
        }
        throw new AssertionError("No handoff after " + Fixture.requests + " lookups");
    }

    private Uri checkPng(MainActivity activity, Intent send) throws Exception {
        assertEquals(Intent.ACTION_SEND, send.getAction());
        assertEquals("image/png", send.getType());
        assertTrue((send.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        Uri stream = send.getParcelableExtra(Intent.EXTRA_STREAM);
        assertEquals("content", stream.getScheme());
        assertEquals(1, send.getClipData().getItemCount());
        assertEquals(stream, send.getClipData().getItemAt(0).getUri());
        try (InputStream in = activity.getContentResolver().openInputStream(stream)) {
            Bitmap image = BitmapFactory.decodeStream(in);
            assertEquals(1080, image.getWidth());
            assertTrue(image.getHeight() > 1000);
            image.recycle();
        }
        return stream;
    }

    @Test public void coldChooserThenWarmDefault() throws Exception {
        Fixture.requests.set(0);
        BeamEngine.prefs(RuntimeEnvironment.getApplication()).edit()
                .putBoolean(BeamEngine.KEY_USE_DEFAULT, false)
                .putLong("update_checked_at", System.currentTimeMillis()).commit();
        MainActivity activity = Robolectric.buildActivity(MainActivity.class, incoming()).setup().get();
        Intent chooser = outgoing(activity);
        assertEquals(Intent.ACTION_CHOOSER, chooser.getAction());
        Intent first = chooser.getParcelableExtra(Intent.EXTRA_INTENT);
        assertNull(first.getPackage());
        Uri uri = checkPng(activity, first);
        BeamEngine.prefs(activity).edit().putBoolean(BeamEngine.KEY_USE_DEFAULT, true)
                .putString(BeamEngine.KEY_DEFAULT_PKG, "test.receiver").commit();
        activity.onNewIntent(incoming());
        Intent second = outgoing(activity);
        assertEquals("test.receiver", second.getPackage());
        assertNotEquals(uri, checkPng(activity, second));
        checkPng(activity, first);
        assertEquals(2, Fixture.requests.get());
        assertNull(shadowOf(activity).getNextStartedActivity());

        android.view.View prepare = getField(activity, "prepare");
        assertTrue(prepare.performClick());
        for (int i = 0; i < 500 && (boolean) getField(activity, "busy"); i++) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(20);
        }
        BeamEngine.ShareReady[] preview = getField(activity, "lastPrepared");
        assertNotNull(preview);
        assertEquals("image/png", preview[0].mimeType);
        assertNull(shadowOf(activity).getNextStartedActivity());

        // The same entry point must still pass through the original photos.
        for (String link : new String[]{"https://x.com/ana/status/456", "https://i.redd.it/photo123.png"}) {
            activity.onNewIntent(incoming().putExtra(Intent.EXTRA_TEXT, link));
            Intent media = outgoing(activity);
            assertEquals("image/png", media.getType());
            Uri photo = media.getParcelableExtra(Intent.EXTRA_STREAM);
            try (InputStream in = activity.getContentResolver().openInputStream(photo)) {
                assertEquals(128, BitmapFactory.decodeStream(in).getWidth());
            }
        }
    }
}
