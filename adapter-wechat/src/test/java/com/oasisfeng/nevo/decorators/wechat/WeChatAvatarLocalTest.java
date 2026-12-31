package com.oasisfeng.nevo.decorators.wechat;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class WeChatAvatarLocalTest {
    @Test public void loadsCurrentWeChatAvatarCacheLayout() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        String username = "wxid_test_avatar";
        byte[] digest = MessageDigest.getInstance("MD5").digest(username.getBytes(StandardCharsets.UTF_8));
        StringBuilder md5 = new StringBuilder();
        for (byte b : digest) md5.append(String.format("%02x", b));
        File dir = new File(context.getDataDir(), "MicroMsg/avatar/" + md5);
        assertNotNull(dir);
        if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("mkdir failed");
        Bitmap source = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.MAGENTA);
        File file = new File(dir, "user_" + md5 + ".png");
        try (FileOutputStream out = new FileOutputStream(file)) {
            source.compress(Bitmap.CompressFormat.PNG, 100, out);
        }

        Bitmap loaded = WeChatAvatar.loadLocalAvatar(context, username);
        assertNotNull(loaded);
        assertEquals(Color.MAGENTA, loaded.getPixel(8, 8));
    }
}
