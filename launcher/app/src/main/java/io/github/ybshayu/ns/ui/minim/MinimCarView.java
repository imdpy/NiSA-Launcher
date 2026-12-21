package io.github.ybshayu.ns.ui.minim;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import io.github.ybshayu.ns.R;
import io.github.ybshayu.ns.data.Prefs;

/**
 * 极简导航卡的"车模"（v2.9.0 起路面已按用户要求移除，只留车）。
 *
 * 车模使用两张内置 SUV 俯视图（mm_car_suv / mm_car_suv_drak，
 * 同一几何：251×284，实车 bbox 144×208，MinimHome.rebuild() 重建时按 MinimSkin 选）。
 *
 * 布局约定（防遮挡的关键）：本视图由 {@link MinimNavCard} 放进竖向布局流的
 * **弹性空档**（weight=1 的 spacer 位）：顶部卡/红绿灯/电子眼/车道行弹出时，
 * 空档自动变矮，结构上车模永远拿不到能盖住其它内容的空间——
 * 空闲时显得大，信息多时自动让位。
 *
 * v2.9.1（用户反馈"太大 + 下方留白"）：
 *  - 车模缩小到 v2.9.0 的 2/3（实车宽约卡宽 41%）；
 *  - 构造期扫描 alpha 求实车像素包围盒，绘制时只画 bbox 区域——位图四周的
 *    透明边不再参与定位，车底正好贴住视图底缘（cj 信息条上方），
 *    下方不再有大片留白。
 *
 * v1.0.4：车底下方按用户指定画一块蓝底白字车牌，
 * 车模整体在车牌块之上排队，布局关系不变（车底仍贴车牌块上沿，不压别的卡）。
 *
 * v1.0.7：牌号与「是否显示」改由设置页控制（Prefs.getPlateText / getPlateShow），
 * 不再写死常量。隐藏时车牌块高度归零，车模直接把这块空间收回去。
 */
public class MinimCarView extends View {

    /** 牌号与显隐来自设置页（v1.0.7）；每次重绘前刷新一次，SharedPreferences 是内存缓存，够便宜。 */
    private final Prefs prefs;
    private String plateStr = Prefs.PLATE_DEFAULT;
    private boolean plateShow = true;

    /** 车牌块（间距 + 牌照）占视图高的比例；空档变矮时整块等比缩。 */
    private static final float PLATE_BLOCK_FRAC = 0.17f;
    /** 真车牌 440×140 → 高/宽 ≈ 0.318。 */
    private static final float PLATE_H_OVER_W = 140f / 440f;
    /** 牌照宽度上限（卡宽比例），防止空档很高时车牌胖成一块砖。 */
    private static final float PLATE_W_FRAC = 0.52f;

    /** 位图带透明边时的兜底比例（实车高/实车宽，144×208 实测）。 */
    private static final float FALLBACK_H_OVER_W = 208f / 144f;

    /** v2.9.1：实车宽目标 = v2.9.0 的 62% × 2/3 ≈ 卡宽 41.3%；高度上限同步 ×2/3。 */
    private static final float CAR_W_FRAC = 0.62f * 2f / 3f;
    private static final float CAR_H_FRAC = 0.92f * 2f / 3f;

    private final Bitmap car;
    /** alpha 包围盒（实车像素区域），构造期扫描一次；空 Rect = 用整图兜底。 */
    private final Rect bbox = new Rect();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    /** 车牌：蓝底 + 白边 + 白字，真牌配色，昼夜都不变。 */
    private final Paint plateFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint plateEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint plateText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private final RectF plateRect = new RectF();

    public MinimCarView(Context c) {
        super(c);
        prefs = new Prefs(c);
        car = BitmapFactory.decodeResource(getResources(),
                MinimSkin.night() ? R.drawable.mm_car_suv_drak : R.drawable.mm_car_suv);
        plateFill.setColor(0xFF1558B0);          // 蓝牌底
        plateFill.setStyle(Paint.Style.FILL);
        plateEdge.setColor(0xFFFFFFFF);          // 牌面白边
        plateEdge.setStyle(Paint.Style.STROKE);
        plateText.setColor(0xFFFFFFFF);          // 白字
        plateText.setTextAlign(Paint.Align.CENTER);
        plateText.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        scanBbox();
        reloadPlate();
    }

    /** 设置页改完牌号 / 显隐后调这个：重读偏好并重绘。 */
    public void reloadPlate() {
        try {
            plateStr = prefs.getPlateText();
            plateShow = prefs.getPlateShow();
        } catch (Throwable ignored) {
            /* 偏好读失败就用上一次的值，别让车模整块消失 */
        }
        invalidate();
    }

    /** 位图 251×284 带透明边，扫描 alpha>8 的包围盒（实车约 144×208）。 */
    private void scanBbox() {
        if (car == null) return;
        int w = car.getWidth(), h = car.getHeight();
        int[] px = new int[w * h];
        car.getPixels(px, 0, w, 0, 0, w, h);
        int minX = w, minY = h, maxX = -1, maxY = -1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                if ((px[row + x] >>> 24) > 8) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < minX || maxY < minY) return;   // 全透明兜底：onDraw 用整图
        bbox.set(minX, minY, maxX + 1, maxY + 1);
    }

    @Override
    protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        if (w < 10 || h < 10 || car == null) return;

        /* 车底下方留出车牌块（v1.0.4）：车模只在剩余高度里排，
         * 空档变矮时车牌跟着等比缩，仍不越出视图。
         * v1.0.7：设置里关掉显示时这块高度归零，车模重新占满。 */
        float plateBlock = plateShow ? h * PLATE_BLOCK_FRAC : 0f;
        float availH = Math.max(1f, h - plateBlock);

        /* 实车宽 = 卡宽的 41.3%（v2.9.0 的 2/3），实车高不超过可用高度的 61.3%
         *（弹性空档变矮时自动让位）。bbox 裁剪后 carW 就是实车宽，无需还原透明边。 */
        float hOverW = bbox.width() > 0 && bbox.height() > 0
                ? (float) bbox.height() / bbox.width() : FALLBACK_H_OVER_W;
        float carW = Math.min(w * CAR_W_FRAC, (availH * CAR_H_FRAC) / hOverW);
        float carH = carW * hOverW;

        if (bbox.width() > 0 && bbox.height() > 0) {
            src.set(bbox);
        } else {
            src.set(0, 0, car.getWidth(), car.getHeight());
        }
        /* 车底贴车牌块上沿（原来贴视图底缘），水平居中。 */
        float carBottom = h - plateBlock;
        dst.set((w - carW) / 2f, carBottom - carH, (w + carW) / 2f, carBottom);
        cv.drawBitmap(car, src, dst, paint);

        if (plateShow) drawPlate(cv, w, carBottom, plateBlock);
    }

    /**
     * 车模正下方的车牌：蓝底、白边、白字，比例按真牌 440×140。牌号取 plateText。
     *
     * @param carBottom 车模底缘 y
     * @param blockH    车牌块总高（含与车的间距）
     */
    private void drawPlate(Canvas cv, float w, float carBottom, float blockH) {
        float gap = blockH * 0.20f;
        float plateH = blockH - gap;
        if (plateH < 6f) return;                       // 空档被压得太矮：宁可不画，别糊成一条线

        float plateW = Math.min(plateH / PLATE_H_OVER_W, w * PLATE_W_FRAC);
        plateH = plateW * PLATE_H_OVER_W;
        float left = (w - plateW) / 2f;
        float top = carBottom + gap;
        float radius = plateH * 0.18f;
        plateRect.set(left, top, left + plateW, top + plateH);

        cv.drawRoundRect(plateRect, radius, radius, plateFill);
        plateEdge.setStrokeWidth(Math.max(1f, plateH * 0.055f));
        cv.drawRoundRect(plateRect, radius, radius, plateEdge);

        /* 字号 = 牌高 66%，超宽再压（7 位汉字+字母+数字，按实际测量收口）。 */
        float size = plateH * 0.66f;
        plateText.setTextSize(size);
        float maxW = plateW * 0.86f;
        float textW = plateText.measureText(plateStr);
        if (textW > maxW) plateText.setTextSize(size * maxW / textW);

        Paint.FontMetrics fm = plateText.getFontMetrics();
        float baseline = top + plateH / 2f - (fm.ascent + fm.descent) / 2f;
        cv.drawText(plateStr, w / 2f, baseline, plateText);
    }
}
