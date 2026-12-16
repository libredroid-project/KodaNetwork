// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.graphics.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Read available artwork directly from the installed add-ons, never load their code. */
final class InventoryIcons {
    private InventoryIcons() {}

    static Map<String,byte[]> local(File serverDir,Collection<PlayerInventory.Stack> stacks) {
        Map<String,byte[]> result=new HashMap<>();
        Set<String> missing=new HashSet<>();
        for (var item:stacks) {
            if (item.id.matches("[a-z0-9._-]+:[a-z0-9_./-]+") && !item.id.contains("..")
                    && !item.id.startsWith("minecraft:")) missing.add(item.id);
        }
        if (missing.isEmpty()) return result;
        File[] jars=new File(serverDir,"mods").listFiles(file -> file.getName().endsWith(".jar"));
        if (jars==null) return result;
        int total=0;
        for (File jar:jars) {
            if (missing.isEmpty() || Thread.currentThread().isInterrupted() || total>2*1024*1024) break;
            if (!jar.isFile() || java.nio.file.Files.isSymbolicLink(jar.toPath())) continue;
            try (ZipFile zip=new ZipFile(jar)) {
                Iterator<String> keys=missing.iterator();
                while (keys.hasNext()) {
                    String key=keys.next();
                    String[] parts=key.split(":",2);
                    for (String folder:new String[]{"item","block","items","blocks"}) {
                        ZipEntry png=zip.getEntry("assets/"+parts[0]+"/textures/"+folder+"/"+parts[1]+".png");
                        if (png==null || png.getSize()<=0 || png.getSize()>262144) continue;
                        byte[] bytes=new byte[(int)png.getSize()];
                        try(DataInputStream in=new DataInputStream(zip.getInputStream(png))) { in.readFully(bytes); }
                        BitmapFactory.Options size=new BitmapFactory.Options();
                        size.inJustDecodeBounds=true;
                        BitmapFactory.decodeByteArray(bytes,0,bytes.length,size);
                        if (size.outWidth<=0 || size.outHeight<=0 || size.outWidth>512 || size.outHeight>2048) continue;
                        result.put(key,bytes);
                        total+=bytes.length;
                        keys.remove();
                        break;
                    }
                }
            } catch (IOException ignored) {}
        }
        return result;
    }

    /** Original category glyphs stay visible while the texture is loading or offline. */
    static Bitmap fallback(PlayerInventory.Stack item,boolean light) {
        String name=item.id.substring(item.id.indexOf(':')+1);
        Bitmap bmp=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(bmp);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        int color=Color.HSVToColor(new float[]{Math.floorMod(name.hashCode(),360),.52f,light?.57f:.96f});
        if (name.contains("diamond")) color=0xFF3AD9DB;
        else if (name.contains("gold")) color=0xFFFFC857;
        else if (name.contains("iron") || name.contains("silver")) color=0xFFD8E1ED;
        else if (name.contains("stone")) color=0xFF999698;
        else if (name.contains("emerald")) color=0xFF36CD79;
        paint.setColor(color);
        if (name.endsWith("_helmet") || name.endsWith("_cap")) {
            canvas.drawRoundRect(7,11,57,51,12,12,paint);
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            canvas.drawRoundRect(16,28,48,57,6,6,paint);
            paint.setXfermode(null);
            paint.setColor(0x75FFFFFF);
            canvas.drawRoundRect(14,15,37,21,3,3,paint);
        } else if (name.contains("torch")) {
            canvas.rotate(24,32,32);
            paint.setColor(0xFFCE8D46);
            canvas.drawRoundRect(26,22,38,61,3,3,paint);
            paint.setColor(0xFFFF7532);
            canvas.drawOval(19,5,45,34,paint);
            paint.setColor(0xFFFFE57B);
            canvas.drawOval(26,13,38,30,paint);
        } else if (name.endsWith("pearl") || name.endsWith("_ball") || name.equals("apple")) {
            if (name.endsWith("pearl")) paint.setColor(0xFF219C95);
            if (name.equals("apple")) paint.setColor(0xFFEB5947);
            canvas.drawCircle(32,32,24,paint);
            paint.setColor(0x77092430);
            canvas.drawArc(11,11,53,53,8,90,false,paint);
            paint.setColor(0xC0FFFFFF);
            canvas.drawCircle(23,22,6,paint);
        } else if (name.equals("bread") || name.endsWith("_ingot")) {
            canvas.rotate(-36,32,32);
            if (name.equals("bread")) paint.setColor(0xFFE8A953);
            canvas.drawRoundRect(3,17,61,47,10,10,paint);
            paint.setColor(0xAAFFFFFF);
            for (int i=0;i<3;i++) canvas.drawRoundRect(13+13*i,20,19+13*i,32,3,3,paint);
        } else if (name.endsWith("diamond") || name.endsWith("emerald") || name.endsWith("_gem")) {
            Path gem=new Path();
            gem.moveTo(5,25);gem.lineTo(17,9);gem.lineTo(47,9);gem.lineTo(59,25);gem.lineTo(32,57);gem.close();
            canvas.drawPath(gem,paint);
            paint.setColor(0xA0FFFFFF);
            canvas.drawRoundRect(17,16,42,22,3,3,paint);
        } else if (name.matches(".*(stone|_block|planks|_log|_ore|dirt|gravel|sand|_wool)")) {
            canvas.drawRoundRect(8,8,56,56,6,6,paint);
            paint.setColor(0x66FFFFFF);
            canvas.drawRoundRect(10,10,54,18,3,3,paint);
            paint.setColor(0x55000000);
            canvas.drawRect(12,44,52,54,paint);
            canvas.drawRect(20,25,30,35,paint);
        } else {
            String[] words=item.label().trim().split(" +");
            String abbreviation=words[0].substring(0,Math.min(2,words[0].length()));
            if (words.length>1 && !abbreviation.isEmpty() && !words[words.length-1].isEmpty())
                abbreviation=abbreviation.substring(0,1)+Character.toUpperCase(words[words.length-1].charAt(0));
            paint.setTextSize(30);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(abbreviation,32,41,paint);
        }
        return bmp;
    }
}
