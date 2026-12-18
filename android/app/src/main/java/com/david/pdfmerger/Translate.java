package com.david.pdfmerger;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristic;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentifier;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Translates the text of a PDF on the device (ML Kit) and lays it out as a new PDF. */
class Translate {
    interface Progress { void on(String phase, int done, int total); }

    static class UserError extends Exception { UserError(String m) { super(m); } }

    static byte[] run(String json, Progress progress) throws Exception {
        JSONObject o = new JSONObject(json);
        JSONArray pagesJson = o.getJSONArray("pages");
        List<List<String>> pages = new ArrayList<>();
        int total = 0;
        for (int i = 0; i < pagesJson.length(); i++) {
            JSONArray ps = pagesJson.getJSONArray(i);
            List<String> list = new ArrayList<>();
            for (int k = 0; k < ps.length(); k++) list.add(ps.getString(k));
            total += list.size();
            pages.add(list);
        }

        String tgt = TranslateLanguage.fromLanguageTag(o.getString("tgt"));
        if (tgt == null) throw new UserError("שפת היעד לא נתמכת");
        String src = o.getString("src");
        if ("auto".equals(src)) {
            progress.on("detect", 0, 0);
            StringBuilder sample = new StringBuilder();
            for (List<String> p : pages) for (String s : p) if (sample.length() < 2000) sample.append(s).append('\n');
            LanguageIdentifier id = LanguageIdentification.getClient();
            String tag;
            try { tag = Tasks.await(id.identifyLanguage(sample.toString()), 2, TimeUnit.MINUTES); }
            finally { id.close(); }
            if ("iw".equals(tag)) tag = "he";
            if (tag == null || "und".equals(tag)) throw new UserError("לא הצלחתי לזהות את שפת המקור. בחר אותה ידנית ונסה שוב.");
            src = TranslateLanguage.fromLanguageTag(tag);
            if (src == null) throw new UserError("שפת המקור (" + tag + ") לא נתמכת בתרגום");
        } else {
            src = TranslateLanguage.fromLanguageTag(src);
            if (src == null) throw new UserError("שפת המקור לא נתמכת");
        }
        if (src.equals(tgt)) throw new UserError("הקובץ כבר כתוב בשפת היעד.");

        Translator tr = Translation.getClient(new TranslatorOptions.Builder()
                .setSourceLanguage(src).setTargetLanguage(tgt).build());
        List<List<String>> out = new ArrayList<>();
        try {
            progress.on("model", 0, 0);
            try {
                Tasks.await(tr.downloadModelIfNeeded(new DownloadConditions.Builder().build()), 15, TimeUnit.MINUTES);
            } catch (Exception e) {
                throw new UserError("לא הצלחתי להוריד את חבילת השפה. בפעם הראשונה בכל שפה צריך חיבור לאינטרנט. התחבר ונסה שוב.");
            }
            int done = 0;
            for (List<String> p : pages) {
                List<String> tp = new ArrayList<>();
                for (String s : p) {
                    progress.on("tr", ++done, total);
                    tp.add(Tasks.await(tr.translate(s), 2, TimeUnit.MINUTES));
                }
                out.add(tp);
            }
        } finally {
            tr.close();
        }
        progress.on("pdf", 0, 0);
        return render(out, tgt);
    }

    // A4 in points
    private static final int W = 595, H = 842, M = 48;

    private static byte[] render(List<List<String>> pages, String lang) throws Exception {
        boolean rtl = lang.equals("he") || lang.equals("ar") || lang.equals("fa") || lang.equals("ur");
        TextDirectionHeuristic dir = rtl ? TextDirectionHeuristics.FIRSTSTRONG_RTL : TextDirectionHeuristics.FIRSTSTRONG_LTR;
        TextPaint body = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        body.setColor(Color.BLACK);
        body.setTextSize(12);
        Paint foot = new Paint(Paint.ANTI_ALIAS_FLAG);
        foot.setColor(Color.GRAY);
        foot.setTextSize(9);
        foot.setTextAlign(Paint.Align.CENTER);
        int cw = W - 2 * M;

        PdfDocument doc = new PdfDocument();
        Writer w = new Writer(doc, foot);
        for (int i = 0; i < pages.size(); i++) {
            w.newPage(i + 1);
            for (String para : pages.get(i)) {
                StaticLayout sl = StaticLayout.Builder.obtain(para, 0, para.length(), body, cw)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setTextDirection(dir)
                        .setLineSpacing(0, 1.3f)
                        .build();
                int line = 0, n = sl.getLineCount();
                while (line < n) {
                    float avail = H - M - w.y;
                    int end = line;
                    while (end < n && sl.getLineBottom(end) - sl.getLineTop(line) <= avail) end++;
                    if (end == line) {
                        if (w.y > M) { w.newPage(i + 1); continue; }
                        end = line + 1;
                    }
                    int top = sl.getLineTop(line), bottom = sl.getLineBottom(end - 1);
                    Canvas c = w.page.getCanvas();
                    c.save();
                    c.translate(M, w.y - top);
                    c.clipRect(0, top, cw, bottom);
                    sl.draw(c);
                    c.restore();
                    w.y += bottom - top;
                    line = end;
                    if (line < n) w.newPage(i + 1);
                }
                w.y += 10;
            }
        }
        w.finish();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        doc.writeTo(bos);
        doc.close();
        return bos.toByteArray();
    }

    private static class Writer {
        final PdfDocument doc; final Paint foot;
        PdfDocument.Page page; float y; int count;
        Writer(PdfDocument d, Paint f) { doc = d; foot = f; }
        void newPage(int original) {
            finish();
            page = doc.startPage(new PdfDocument.PageInfo.Builder(W, H, ++count).create());
            page.getCanvas().drawText("" + original, W / 2f, H - 20, foot);
            y = M;
        }
        void finish() { if (page != null) { doc.finishPage(page); page = null; } }
    }
}
