package local.earbuds.ksu;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

import java.util.EnumMap;

final class Images {
    private final EnumMap<HuaweiProtocol.Model, Pods> models = new EnumMap<>(HuaweiProtocol.Model.class);

    Images(Resources resources) {
        load(resources, HuaweiProtocol.Model.BUDS_7I, "buds7i");
        load(resources, HuaweiProtocol.Model.CLIP_2, "clip2");
        load(resources, HuaweiProtocol.Model.CLIP_2_COLLECTOR, "clip2collector");
    }

    Pods get(HuaweiProtocol.Model model) {
        return models.get(model);
    }

    Drawable pair(HuaweiProtocol.Model model, Resources resources) {
        Pods pods = get(model);
        return pods == null ? null : new BitmapDrawable(resources, pods.icon());
    }

    private void load(Resources resources, HuaweiProtocol.Model model, String prefix) {
        Bitmap left = read(resources, prefix + "_left");
        Bitmap right = read(resources, prefix + "_right");
        if (left == null || right == null) return;
        Bitmap icon = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(icon);
        Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
        draw(canvas, left, 0, filter);
        draw(canvas, right, 96, filter);
        models.put(model, new Pods(left, right, icon));
    }

    private static Bitmap read(Resources resources, String name) {
        int id = resources.getIdentifier(name, "drawable", NativeEntry.APP);
        if (id == 0) return null;
        Bitmap image = BitmapFactory.decodeResource(resources, id);
        if (image == null) return null;
        int left = image.getWidth(), top = image.getHeight(), right = 0, bottom = 0;
        int[] row = new int[image.getWidth()];
        for (int y = 0; y < image.getHeight(); y++) {
            image.getPixels(row, 0, row.length, 0, y, row.length, 1);
            for (int x = 0; x < row.length; x++) {
                if ((row[x] >>> 24) < 12) continue;
                left = Math.min(left, x);
                right = Math.max(right, x + 1);
                top = Math.min(top, y);
                bottom = Math.max(bottom, y + 1);
            }
        }
        if (right <= left || bottom <= top) return null;
        return Bitmap.createBitmap(image, left, top, right - left, bottom - top);
    }

    private static void draw(Canvas canvas, Bitmap image, int x, Paint filter) {
        float scale = Math.min(92f / image.getWidth(), 160f / image.getHeight());
        int width = Math.round(image.getWidth() * scale);
        int height = Math.round(image.getHeight() * scale);
        int left = x + (96 - width) / 2;
        int top = (192 - height) / 2;
        canvas.drawBitmap(image, null, new Rect(left, top, left + width, top + height), filter);
    }

    record Pods(Bitmap left, Bitmap right, Bitmap icon) {}
}
