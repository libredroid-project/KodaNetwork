// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import com.bumptech.glide.Glide;
import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.util.*;
import java.io.File;
import java.util.*;

/** A stable, width-aware view of the last complete player save. No writes or commands. */
final class PlayerInventory {
    private static final String TEXTURES = "https://cdn.jsdelivr.net/gh/InventivetalentDev/minecraft-assets@1.21.4/assets/minecraft/textures/";
    private static final int[] GEAR = {103,102,101,100,-106};
    private final Activity host;
    private final LinearLayout body;
    private final Map<Integer, FrameLayout> slots = new HashMap<>();
    private final Map<Integer, Stack> displayed = new HashMap<>();
    private final TextView message;
    private final boolean light;
    private boolean connected, loaded;
    private View enderTitle;

    static final class Stack {
        final String id;
        final int count, damage;
        final boolean enchanted;
        Stack(Map<?,?> item) {
            Object value = item.get("id");
            id = value == null ? "" : value.toString();
            count = number(item,"count",number(item,"Count",1));
            Map<?,?> components = map(item.get("components")), tag = map(item.get("tag"));
            damage = number(components,"minecraft:damage",number(tag,"Damage",number(item,"Damage",0)));
            enchanted = components.containsKey("minecraft:enchantments") || tag.containsKey("Enchantments") || tag.containsKey("ench");
        }
        String label() {
            String name = id.substring(id.indexOf(':')+1).replace('_',' ');
            return name.isEmpty() ? id : Character.toUpperCase(name.charAt(0)) + name.substring(1);
        }
        boolean same(Stack other) {
            return other!=null && count==other.count && damage==other.damage && enchanted==other.enchanted && id.equals(other.id);
        }
    }

    private static int number(Map<?,?> map,String key,int fallback) {
        return map.get(key) instanceof Number n ? n.intValue() : fallback;
    }
    private static Map<?,?> map(Object value) { return value instanceof Map<?,?> m ? m : Collections.emptyMap(); }
    private static void add(Map<Integer,Stack> out,int slot,Map<?,?> item) {
        Stack stack = new Stack(item);
        if (!stack.id.isEmpty() && !stack.id.equals("minecraft:air") && stack.count>0) out.put(slot,stack);
    }

    static Map<Integer,Stack> decode(Map<String,Object> data) {
        if (data == null) return null;
        Object list = data.containsKey("Inventory") ? data.get("Inventory") : data.get("inventory");
        if (!(list instanceof List<?>) && !(data.get("equipment") instanceof Map<?,?>)) return null;
        Map<Integer,Stack> items = new HashMap<>();
        for (boolean ender : new boolean[]{false,true}) {
            Object raw = ender ? data.getOrDefault("EnderItems",data.get("ender_items")) : list;
            if (!(raw instanceof List<?> entries)) continue;
            for (Object entry : entries) {
                Map<?,?> item = map(entry);
                int slot = number(item,"Slot",number(item,"slot",-1));
                if (slot==150) slot=-106;
                if (ender ? slot>=0 && slot<27 : slot>=0 && slot<36 || slot>=100 && slot<=103 || slot==-106)
                    add(items,ender ? 200+slot : slot,item.get("item") instanceof Map<?,?> nested ? nested : item);
            }
        }
        Map<?,?> equipment=map(data.get("equipment"));
        String[] parts={"head","chest","legs","feet","offhand"};
        for (int i=0;i<GEAR.length;i++) add(items,GEAR[i],map(equipment.get(parts[i])));
        return items;
    }

    static final class Snapshot {
        final Map<Integer,Stack> items;
        final boolean backup;
        final Map<String,byte[]> textures;
        final File path;
        final long modified, size;

        Snapshot(File file) { this(file,null); }

        Snapshot(File file,File serverDir) {
            path=file;
            modified=file.lastModified();
            size=file.length();
            Map<Integer,Stack> current = file.isFile() ? decode(NbtParser.parsePlayerDat(file)) : null;
            File old = new File(file.getPath()+"_old");
            backup = current==null && old.isFile();
            items = backup ? decode(NbtParser.parsePlayerDat(old)) : current;
            textures = serverDir==null || items==null ? Collections.emptyMap() : InventoryIcons.local(serverDir,items.values());
        }

        boolean current(File file) {
            return !backup && items!=null && path.equals(file) && modified==file.lastModified() && size==file.length();
        }
    }

    PlayerInventory(Activity host, LinearLayout body) {
        this.host=host;
        this.body=body;
        light=ThemeHelper.isLightMode(host);
        message = label(R.string.player_snapshot_missing);
    }
    private int dp(int px) { return Math.round(px*host.getResources().getDisplayMetrics().density); }
    private TextView label(int text) {
        TextView title = new TextView(host);
        title.setText(text);
        title.setTextColor(light ? 0xFF585453 : 0xFFBCBCC6);
        title.setTextSize(13);
        title.setPadding(0,dp(8),0,dp(6));
        body.addView(title);
        return title;
    }
    private void row(int start) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        body.addView(row,new LinearLayout.LayoutParams(-1,-2));
        for (int i=0;i<9;i++) {
            FrameLayout cell = new FrameLayout(host) {
                @Override protected void onMeasure(int w,int h) {
                    super.onMeasure(w,MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w),MeasureSpec.EXACTLY));
                }
            };
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,-2,1);
            lp.setMargins(dp(1),dp(1),dp(1),dp(1));
            row.addView(cell,lp);
            if (start<0 && i>=GEAR.length) continue;
            slots.put(start<0 ? GEAR[i] : start+i,cell);
            LayoutInflater.from(host).inflate(R.layout.item_inventory_slot,cell,true);
            cell.getChildAt(0).setLayoutParams(new FrameLayout.LayoutParams(-1,-1));
            background(cell,false);
        }
    }
    private void background(FrameLayout cell,boolean enchanted) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(5));
        bg.setColor(light ? 0xFFEFECE7 : 0xFF342D29);
        bg.setStroke(dp(1),enchanted ? 0xFFB88CFF : light ? 0xFFD8D0CB : 0xFF504641);
        cell.setBackground(bg);
    }

    void render(Snapshot snapshot) {
        if (snapshot==null || snapshot.items==null || (snapshot.backup && loaded)) {
            message.setText(loaded ? R.string.player_snapshot_old : R.string.player_snapshot_missing);
            return;
        }
        Map<Integer,Stack> items = snapshot.items;
        if (!loaded) {
            label(R.string.player_gear);
            row(-1);
            label(R.string.pm_inventory);
            for (int start : new int[]{9,18,27,0}) {
                if (start==0) body.addView(new View(host),-1,dp(6));
                row(start);
            }
            loaded=true;
        }
        boolean ender=false;
        for (int slot : items.keySet()) if (slot>=200) ender=true;
        if (ender && enderTitle==null) {
            enderTitle=label(R.string.player_ender);
            for(int start : new int[]{200,209,218}) row(start);
        }
        if (enderTitle!=null) for(int i=body.indexOfChild(enderTitle);i<body.getChildCount();i++)
            body.getChildAt(i).setVisibility(ender ? View.VISIBLE : View.GONE);
        boolean online = OnlineFeatures.available(host);
        for (Map.Entry<Integer,FrameLayout> entry:slots.entrySet()) {
            int id=entry.getKey();
            Stack item=items.get(id), previous=displayed.get(id);
            if (item==null && previous==null || item!=null && item.same(previous) && !(online && !connected)) continue;
            bind(entry.getValue(),item,online,item==null ? null : snapshot.textures.get(item.id));
        }
        connected=online;
        displayed.clear();
        displayed.putAll(items);
        message.setText(snapshot.backup ? R.string.player_snapshot_old :
                items.isEmpty() ? R.string.player_empty : R.string.player_item_help);
    }

    private void bind(FrameLayout cell,Stack stack,boolean online,byte[] local) {
        ImageView icon=cell.findViewById(R.id.iv_item_icon);
        TextView count=cell.findViewById(R.id.tv_item_count);
        Glide.with(host).clear(icon);
        icon.setImageDrawable(null);
        background(cell,stack!=null && stack.enchanted);
        count.setVisibility(stack!=null && stack.count>1 ? View.VISIBLE : View.GONE);
        cell.setOnClickListener(null);
        cell.setClickable(stack!=null);
        cell.setFocusable(stack!=null);
        cell.setContentDescription(null);
        if (stack==null) return;
        count.setText(String.valueOf(stack.count));
        cell.setContentDescription(stack.label()+" × "+stack.count);
        cell.setOnClickListener(v -> {
            KodaSheet sheet=KodaSheet.menu(host,stack.label(),stack.id);
            sheet.text(host.getString(R.string.player_count)+"   "+stack.count,0xFFF0F0F0);
            if (stack.damage>0) sheet.text(host.getString(R.string.player_wear)+"   "+stack.damage,0xFFF0F0F0);
            sheet.showStyled();
        });
        var placeholder=new android.graphics.drawable.BitmapDrawable(host.getResources(),InventoryIcons.fallback(stack,light));
        icon.setImageDrawable(placeholder);
        if (local!=null) {
            Glide.with(host).load(local).placeholder(placeholder).error(placeholder).dontAnimate().into(icon);
            return;
        }
        // Keep private mod IDs local. Use the existing texture source only for vanilla IDs.
        if (!stack.id.matches("(?:minecraft:)?[a-z0-9_]{1,80}")) return;
        String name=stack.id.replace("minecraft:","");
        name=switch(name) {
            case "wooden_door" -> "oak_door";
            case "planks" -> "oak_planks";
            case "log" -> "oak_log";
            case "reeds" -> "sugar_cane";
            case "speckled_melon" -> "glistering_melon_slice";
            case "totem" -> "totem_of_undying";
            case "fireworks" -> "firework_rocket";
            case "golden_rail" -> "powered_rail";
            case "skull" -> "skeleton_skull";
            case "5" -> "oak_planks";
            case "1" -> "stone";
            case "3" -> "dirt";
            default -> name;
        };
        String alias=switch(name) {
            case "grass_block" -> "grass_block_side";
            case "crafting_table","furnace","blast_furnace","smoker","dropper","dispenser","observer" -> name+"_front";
            case "tnt","barrel","jukebox","grindstone" -> name+"_side";
            case "piston","enchanting_table" -> name+"_top";
            case "sticky_piston" -> "piston_top_sticky";
            case "stonecutter" -> "stonecutter_side";
            case "lectern" -> "lectern_base";
            default -> name;
        };
        var requests=Glide.with(host);
        String fallback=switch(name) {
            case "chest" -> "entity/chest/normal";
            case "trapped_chest" -> "entity/chest/trapped";
            case "ender_chest" -> "entity/chest/ender";
            case "shield" -> "entity/shield/base";
            default -> name.endsWith("_bed") ? "entity/bed/"+name.substring(0,name.length()-4) : "block/"+alias;
        };
        var block=requests.load(TEXTURES+fallback+".png").onlyRetrieveFromCache(!online)
                .placeholder(placeholder).error(placeholder).dontAnimate();
        requests.load(TEXTURES+"item/"+name+".png").onlyRetrieveFromCache(!online)
                .placeholder(placeholder).error(block).dontAnimate().into(icon);
    }
}
