package com.stemnotes;

import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;

import java.io.ByteArrayOutputStream;

/** Fabrique un PDF (A4) avec le titre du morceau et ses paroles, sans bibliothèque externe. */
final class LyricsPdf {

    private static final int PAGE_W = 595, PAGE_H = 842, MARGIN = 52;

    private LyricsPdf() {}

    static byte[] build(String title, String source, String lyrics) throws Exception {
        PdfDocument doc = new PdfDocument();
        try {
            Paint titleP = new Paint(Paint.ANTI_ALIAS_FLAG);
            titleP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            titleP.setTextSize(22);
            titleP.setColor(Color.rgb(38, 38, 38));
            Paint bodyP = new Paint(Paint.ANTI_ALIAS_FLAG);
            bodyP.setTypeface(Typeface.SANS_SERIF);
            bodyP.setTextSize(13);
            bodyP.setColor(Color.rgb(38, 38, 38));
            Paint noteP = new Paint(Paint.ANTI_ALIAS_FLAG);
            noteP.setTypeface(Typeface.SANS_SERIF);
            noteP.setTextSize(10);
            noteP.setColor(Color.rgb(122, 116, 102));

            float width = PAGE_W - 2f * MARGIN;
            int pageNo = 1;
            PdfDocument.Page page = doc.startPage(new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create());
            android.graphics.Canvas c = page.getCanvas();
            float y = MARGIN + 22;

            // titre (peut tenir sur plusieurs lignes)
            for (String l : wrap(title, titleP, width)) {
                c.drawText(l, MARGIN, y, titleP);
                y += 28;
            }
            if (source != null && !source.isEmpty()) {
                c.drawText("Paroles · " + source, MARGIN, y - 6, noteP);
                y += 6;
            }
            y += 12;

            float lh = 19f;
            String[] lines = lyrics == null ? new String[0] : lyrics.split("\n", -1);
            for (String raw : lines) {
                java.util.List<String> parts = raw.trim().isEmpty()
                        ? java.util.Collections.singletonList("")
                        : wrap(raw.trim(), bodyP, width);
                for (String p : parts) {
                    if (y > PAGE_H - MARGIN) {
                        doc.finishPage(page);
                        pageNo++;
                        page = doc.startPage(new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create());
                        c = page.getCanvas();
                        y = MARGIN + 13;
                    }
                    if (!p.isEmpty()) c.drawText(p, MARGIN, y, bodyP);
                    y += p.isEmpty() ? lh * 0.7f : lh;
                }
            }
            doc.finishPage(page);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            doc.writeTo(bo);
            return bo.toByteArray();
        } finally {
            doc.close();
        }
    }

    /** Coupe une ligne trop longue aux espaces pour qu'elle tienne dans la largeur. */
    private static java.util.List<String> wrap(String text, Paint p, float width) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String[] words = text.split("\\s+");
        StringBuilder cur = new StringBuilder();
        for (String w : words) {
            String test = cur.length() == 0 ? w : cur + " " + w;
            if (p.measureText(test) <= width || cur.length() == 0) {
                cur = new StringBuilder(test);
            } else {
                out.add(cur.toString());
                cur = new StringBuilder(w);
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        if (out.isEmpty()) out.add("");
        return out;
    }
}
