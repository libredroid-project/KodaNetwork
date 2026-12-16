// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import com.google.zxing.*;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.common.BitMatrix;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.model.ServerInstance;
import eu.kodanetwork.mchost.model.ServerRepo;
import eu.kodanetwork.mchost.util.KodaSheet;
import java.io.*;
import java.nio.file.*;
import java.util.*;

final class ServerArtwork {
    static void invite(Activity host,ServerInstance server,String caption,String target) {
        try {
            Bitmap card=Bitmap.createBitmap(900,1130,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(card);
            canvas.drawColor(0xFF1F1A18);
            Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(host,R.font.font_koda));
            paint.setColor(0xFFFF9B43);
            paint.setTextSize(34);
            canvas.drawText("KodaHosting",450,76,paint);
            paint.setColor(Color.WHITE);
            paint.setTextSize(48);
            String name=server.getName().replace('\n',' ');
            if (paint.measureText(name)>795) name=name.substring(0,paint.breakText(name,true,750,null))+"…";
            canvas.drawText(name,450,154,paint);
            BitMatrix qr=new QRCodeWriter().encode(target,BarcodeFormat.QR_CODE,760,760,
                    Collections.singletonMap(EncodeHintType.CHARACTER_SET,"UTF-8"));
            paint.setAntiAlias(false);
            canvas.drawRoundRect(50,204,850,1004,38,38,paint);
            paint.setColor(Color.BLACK);
            for (int y=0;y<qr.getHeight();y++) {
                for (int x=0;x<qr.getWidth();) {
                    if (!qr.get(x,y)) {x++;continue;}
                    int from=x;
                    while(x<qr.getWidth() && qr.get(x,y)) x++;
                    canvas.drawRect(70+from,224+y,70+x,225+y,paint);
                }
            }
            paint.setAntiAlias(true);
            paint.setColor(Color.WHITE);
            paint.setTextSize(34);
            if(paint.measureText(caption)>800) paint.setTextSize(34*800/paint.measureText(caption));
            canvas.drawText(caption,450,1075,paint);
            ImageView image=new ImageView(host);
            image.setImageBitmap(card);
            image.setContentDescription(caption);
            KodaSheet sheet=KodaSheet.create(host,host.getString(R.string.tool_invite),caption);
            sheet.add(image,320);
            sheet.primary(host.getString(R.string.tool_share),v -> {
                try {
                    File dir=new File(host.getCacheDir(),"exports");
                    dir.mkdirs();
                    File[] expired=dir.listFiles(f -> f.getName().startsWith("invite-") &&
                            f.lastModified()<System.currentTimeMillis()-86400000L);
                    if (expired!=null) for (File old:expired) old.delete();
                    File file=File.createTempFile("invite-",".png",dir);
                    png(card,file);
                    Uri uri=FileProvider.getUriForFile(host,host.getPackageName()+".fileprovider",file);
                    Intent intent=new Intent(Intent.ACTION_SEND).setType("image/png")
                            .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    host.startActivity(Intent.createChooser(intent,host.getString(R.string.tool_share)));
                } catch(Exception e) { failed(host); }
            });
            sheet.showStyled();
        } catch(Exception e) { failed(host); }
    }

    private static void failed(Activity host) {
        Toast.makeText(host,R.string.tool_file_error,Toast.LENGTH_LONG).show();
    }

    private static void png(Bitmap bitmap,File file) throws IOException {
        try(OutputStream out=new FileOutputStream(file)) {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG,100,out)) throw new IOException();
        }
    }

    static void icon(Activity host,ServerInstance server) {
        KodaSheet sheet=KodaSheet.create(host,host.getString(R.string.tool_icon),host.getString(R.string.tool_paint));
        PixelGrid grid=new PixelGrid(host);
        sheet.add(grid,268);
        LinearLayout colors=new LinearLayout(host);
        int[] palette={0xFF211F22,0xFFFFFFFF,0xFFFF923F,0xFFE44F61,0xFFFFD75E,0xFF50C98A,0xFF58ADFF,0xFFA780FF};
        int dp=(int)(host.getResources().getDisplayMetrics().density*4);
        for (int i=0;i<palette.length;i++) {
            int color=palette[i];
            View item=new View(host);
            item.setContentDescription(host.getString(R.string.tool_color,i+1));
            GradientDrawable swatch=new GradientDrawable();
            swatch.setCornerRadius(dp*2);
            swatch.setColor(color);
            item.setBackground(swatch);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,1);
            lp.setMargins(dp,dp,dp,dp);
            colors.addView(item,lp);
            item.setOnClickListener(v -> {
                grid.ink=color;
                for(int n=0;n<colors.getChildCount();n++) {
                    View child=colors.getChildAt(n);
                    child.setAlpha(child==v?1f:0.6f);
                    child.setScaleY(child==v?1f:0.72f);
                    child.setSelected(child==v);
                }
            });
        }
        colors.getChildAt(2).performClick();
        sheet.add(colors,48);
        sheet.secondary(host.getString(R.string.tool_undo),v -> grid.undo());
        sheet.primary(host.getString(R.string.chat_save),v -> {
            if (server.hasFileWork() || server.isUpdating()) { failed(host);return; }
            File root=new File(server.getServerDir());
            try {
                File tmp=File.createTempFile(".icon-",".tmp",root);
                try {
                    Bitmap small=Bitmap.createBitmap(grid.dots,16,16,Bitmap.Config.ARGB_8888);
                    png(Bitmap.createScaledBitmap(small,64,64,false),tmp);
                    Files.move(tmp.toPath(),new File(root,"server-icon.png").toPath(),
                            StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                    ImageView preview=host.findViewById(R.id.iv_server_icon);
                    if(preview!=null) preview.setImageBitmap(Bitmap.createScaledBitmap(small,64,64,false));
                    server.iconRevision++;
                    ServerRepo.get(host).update(server);
                    sheet.sheet.dismiss();
                } finally { tmp.delete(); }
            } catch (Exception e) { failed(host); }
        });
        sheet.showStyled();
    }

    private static final class PixelGrid extends View {
        int[] dots=new int[256];
        int ink;
        final ArrayDeque<int[]> history=new ArrayDeque<>();
        final Paint paint=new Paint();
        PixelGrid(Activity host) { super(host); Arrays.fill(dots,0xFF211F22); setClickable(true); }
        void undo() { if (!history.isEmpty()) dots=history.pop(); invalidate(); }
        float cell() { return Math.min(getWidth(),getHeight())/16f; }
        float left() { return (getWidth()-cell()*16)/2; }
        @Override protected void onDraw(Canvas canvas) {
            float step=cell();
            for(int i=0;i<256;i++) {
                float x=left()+i%16*step,y=i/16*step;
                paint.setColor(dots[i]);
                canvas.drawRect(x,y,x+step-1,y+step-1,paint);
            }
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked()==MotionEvent.ACTION_DOWN) {
                history.push(dots.clone());
                if (history.size()>40) history.removeLast();
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            int x=(int)Math.floor((e.getX()-left())/cell()),y=(int)Math.floor(e.getY()/cell());
            if (x>=0 && x<16 && y>=0 && y<16) {dots[y*16+x]=ink;invalidate();}
            if (e.getActionMasked()==MotionEvent.ACTION_UP || e.getActionMasked()==MotionEvent.ACTION_CANCEL) {
                getParent().requestDisallowInterceptTouchEvent(false);
                performClick();
            }
            return true;
        }
        @Override public boolean performClick() { super.performClick(); return true; }
    }
}
