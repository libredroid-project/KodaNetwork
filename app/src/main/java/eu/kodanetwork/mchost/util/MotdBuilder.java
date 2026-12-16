// SPDX-FileCopyrightText: 2026 KodaHosting
// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.text.*;
import android.view.*;
import android.widget.*;
import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;
import java.util.ArrayDeque;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;

/** Shared editor. Edits stay in a local draft until Apply, which fires one property change. */
public final class MotdBuilder {
    private final Activity host;
    private final EditText source;
    private final BooleanSupplier hex;
    private final int ink, accent;
    private final float d;
    private final ArrayDeque<String> undo=new ArrayDeque<>(), redo=new ArrayDeque<>();
    private boolean restoring;
    private TextView undoButton, redoButton;
    private String previous;

    private MotdBuilder(Activity host,EditText source,BooleanSupplier hex) {
        this.host=host;
        this.source=source;
        this.hex=hex;
        d=host.getResources().getDisplayMetrics().density;
        boolean light=ThemeHelper.isLightMode(host);
        ink=light?0xFF28221F:0xFFF0F0F0;
        accent=light?0xFFAA4400:0xFFFFA35C;
    }

    public static void attach(Activity host,EditText field,BooleanSupplier supportsHex) {
        if (field==null || !(field.getParent() instanceof LinearLayout parent)
                || parent.findViewById(R.id.motd_open)!=null) return;
        MotdBuilder editor=new MotdBuilder(host,field,supportsHex);
        field.setSingleLine(false);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        field.setHorizontallyScrolling(false);
        field.setMinimumHeight(editor.dp(56));
        field.getLayoutParams().height=editor.dp(64);
        LinearLayout row=parent.findViewById(R.id.ll_motd_codes);
        TextView preview=parent.findViewById(R.id.tv_motd_preview);
        int index=parent.indexOfChild(field)+1;
        if (row==null) {
            row=editor.strip();
            row.setId(R.id.ll_motd_codes);
            parent.addView((View)row.getParent(),index++,new LinearLayout.LayoutParams(-1,-2));
        } else row.removeAllViews();
        if (preview==null) {
            preview=new TextView(host);
            preview.setId(R.id.tv_motd_preview);
            parent.addView(preview,index,new LinearLayout.LayoutParams(-1,-2));
        }
        editor.action(row,R.string.motd_edit,editor::open).setId(R.id.motd_open);
        editor.action(row,R.string.motd_line,() -> replace(field,"\n",false));
        editor.action(row,R.string.motd_clean,() -> transform(field,text -> MinecraftColors.toSpannable(text).toString()));
        editor.watchPreview(field,preview,null);
    }

    private int dp(int px) { return Math.round(d*px); }

    private void watchPreview(EditText input,TextView output,TextView info) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF16191E);
        bg.setCornerRadius(dp(10));
        output.setBackground(bg);
        output.setPadding(dp(12),dp(10),dp(12),dp(10));
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextSize(14);
        output.setMinLines(2);
        Runnable update=() -> {
            boolean rgb=hex.getAsBoolean();
            CharSequence rendered=MinecraftColors.toSpannable(MinecraftColors.serverText(input.getText().toString(),rgb));
            output.setText(rendered);
            if (info!=null) {
                int lines=1;
                for(int i=0;i<rendered.length();i++) if(rendered.charAt(i)=='\n') lines++;
                String summary=host.getString(R.string.motd_preview_hint,Character.codePointCount(rendered,0,rendered.length()),lines);
                if (lines>2) summary+="\n"+host.getString(R.string.motd_overflow);
                if (!rgb) summary+="\n"+host.getString(R.string.motd_legacy);
                info.setText(summary);
            }
        };
        input.addTextChangedListener(new Change() {
            @Override public void afterTextChanged(Editable s) { update.run(); }
        });
        output.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (info==null && (r-l!=or-ol || b-t!=ob-ot)) update.run();
        });
        update.run();
    }

    private abstract static class Change implements TextWatcher {
        public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
        public void onTextChanged(CharSequence s,int start,int before,int count) {}
    }

    static void replace(EditText field,String code,boolean wrap) {
        int start=Math.max(0,Math.min(field.getSelectionStart(),field.getSelectionEnd()));
        int end=Math.max(start,Math.max(field.getSelectionStart(),field.getSelectionEnd()));
        String value=wrap && end>start ? code+field.getText().subSequence(start,end)+"&r" : code;
        field.getText().replace(start,end,value);
        int stop=Math.min(field.length(),start+value.length());
        if (wrap && end>start && stop>=start+code.length()+2) field.setSelection(start+code.length(),stop-2);
        else field.setSelection(stop);
    }

    static void transform(EditText field,UnaryOperator<String> transform) {
        int a=field.getSelectionStart(), b=field.getSelectionEnd();
        if (a==b || a<0 || b<0) field.selectAll();
        String selected=field.getText().subSequence(Math.min(field.getSelectionStart(),field.getSelectionEnd()),
                Math.max(field.getSelectionStart(),field.getSelectionEnd())).toString();
        replace(field,transform.apply(selected),false);
    }

    private LinearLayout strip() {
        HorizontalScrollView scroll=new HorizontalScrollView(host);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row=new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        scroll.addView(row,new FrameLayout.LayoutParams(-2,-2));
        return row;
    }
    private LinearLayout strip(KodaSheet sheet) {
        LinearLayout row=strip();
        sheet.add((View)row.getParent());
        return row;
    }
    private TextView action(LinearLayout row,int title,Runnable run) {
        TextView button=action(row,host.getString(title),run);
        button.setTextColor(accent);
        return button;
    }
    private TextView action(LinearLayout row,String title,Runnable run) {
        TextView button=new TextView(host);
        button.setText(title);
        button.setTextColor(ink);
        button.setTextSize(14);
        button.setGravity(Gravity.CENTER);
        button.setMinimumWidth(dp(44));
        button.setMinimumHeight(dp(44));
        button.setPadding(dp(9),0,dp(9),0);
        button.setFocusable(true);
        button.setBackgroundResource(R.drawable.bg_row_press);
        button.setOnClickListener(v -> run.run());
        row.addView(button);
        return button;
    }

    private void palette(KodaSheet sheet,EditText draft) {
        sheet.label(host.getString(R.string.motd_styles));
        for (String line : new String[]{"01234567","89abcdef","lonmkr"}) {
            LinearLayout row=new LinearLayout(host);
            sheet.add(row);
            for (char c : line.toCharArray()) {
                String code="&"+c;
                TextView button=action(row,code,() -> replace(draft,code,c!='r'));
                button.setMinimumWidth(0);
                button.setPadding(0,0,0,0);
                button.setTextSize(13);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(40),1);
                lp.setMargins(dp(1),dp(2),dp(1),dp(2));
                button.setLayoutParams(lp);
                if (Character.digit(c,16)>=0) {
                    int color=MinecraftColors.colorFor(c);
                    GradientDrawable bg=new GradientDrawable();
                    bg.setColor(color);
                    bg.setCornerRadius(dp(6));
                    button.setBackground(bg);
                    button.setTextColor(androidx.core.graphics.ColorUtils.calculateLuminance(color)>.18 ? Color.BLACK:Color.WHITE);
                    button.setTag(R.id.tag_themed,"BLOCKED");
                } else {
                    if (c=='l' || c=='o') button.setTypeface(Typeface.DEFAULT,c=='l'?Typeface.BOLD:Typeface.ITALIC);
                    if (c=='n' || c=='m') button.setPaintFlags(button.getPaintFlags()|
                            (c=='n'?Paint.UNDERLINE_TEXT_FLAG:Paint.STRIKE_THRU_TEXT_FLAG));
                }
            }
        }
    }

    private EditText colorField(KodaSheet sheet,LinearLayout row,String color,int description) {
        EditText field=sheet.field(color,color,false);
        field.setContentDescription(host.getString(description));
        field.setSelectAllOnFocus(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(46),1);
        lp.setMarginEnd(dp(6));
        row.addView(field,lp);
        return field;
    }

    private Integer color(EditText input) {
        String rgb=input.getText().toString().trim();
        if (!rgb.matches("#?[0-9a-fA-F]{6}")) {
            input.setError(host.getString(R.string.motd_invalid));
            input.requestFocus();
            return null;
        }
        return Color.parseColor(rgb.startsWith("#")?rgb:"#"+rgb);
    }

    private void history(EditText draft,ArrayDeque<String> from,ArrayDeque<String> to) {
        if (from.isEmpty()) return;
        to.push(draft.getText().toString());
        restoring=true;
        draft.setText(from.pop());
        draft.setSelection(draft.length());
        restoring=false;
    }

    private void refreshActions() {
        undoButton.setEnabled(!undo.isEmpty());
        redoButton.setEnabled(!redo.isEmpty());
        undoButton.setAlpha(undo.isEmpty()?.45f:1f);
        redoButton.setAlpha(redo.isEmpty()?.45f:1f);
    }

    private void open() {
        undo.clear();
        redo.clear();
        previous=source.getText().toString();
        KodaSheet sheet=KodaSheet.menu(host,host.getString(R.string.motd_edit),null);
        TextView preview=new TextView(host);
        sheet.add(preview);
        TextView info=sheet.text("",0xFFBCBCC6);
        EditText draft=sheet.multiLineField(previous,host.getString(R.string.motd_hint),3);
        draft.setId(R.id.motd_draft);
        draft.setSelection(Math.max(0,source.getSelectionStart()),Math.max(0,source.getSelectionEnd()));
        sheet.add(draft,96);
        watchPreview(draft,preview,info);
        LinearLayout tools=strip(sheet);
        undoButton=action(tools,R.string.motd_undo,() -> history(draft,undo,redo));
        redoButton=action(tools,R.string.motd_redo,() -> history(draft,redo,undo));
        undoButton.setId(R.id.motd_undo_btn);
        redoButton.setId(R.id.motd_redo_btn);
        action(tools,R.string.motd_line,() -> replace(draft,"\n",false));
        action(tools,R.string.motd_clean,() -> transform(draft,text -> MinecraftColors.toSpannable(text).toString()));
        refreshActions();
        draft.addTextChangedListener(new Change() {
            @Override public void afterTextChanged(Editable text) {
                String value=text.toString();
                if (previous.equals(value)) return;
                if (!restoring) {
                    undo.push(previous);
                    while (undo.size()>60) undo.removeLast();
                    redo.clear();
                }
                previous=value;
                refreshActions();
            }
        });
        sheet.text(host.getString(R.string.motd_guide),0xFFBCBCC6);
        palette(sheet,draft);
        sheet.label(host.getString(R.string.motd_colors));
        LinearLayout colors=new LinearLayout(host);
        sheet.add(colors);
        EditText start=colorField(sheet,colors,"#FF8738",R.string.motd_start_color);
        EditText end=colorField(sheet,colors,"#E17CFC",R.string.motd_end_color);
        start.setId(R.id.motd_start);
        end.setId(R.id.motd_end);
        LinearLayout effects=strip(sheet);
        action(effects,R.string.motd_color,() -> {
            Integer rgb=color(start);
            if (rgb!=null) replace(draft,String.format(java.util.Locale.ROOT,"&#%06X",rgb&0xffffff),true);
        });
        action(effects,R.string.motd_gradient,() -> {
            Integer a=color(start), b=color(end);
            if (a==null || b==null) return;
            transform(draft,text -> MinecraftColors.gradient(text,a,b));
        }).setId(R.id.motd_gradient_btn);
        sheet.label(host.getString(R.string.motd_examples));
        for (int id:new int[]{R.string.motd_template_welcome,R.string.motd_template_work,R.string.motd_template_event}) {
            String sample=host.getString(id);
            TextView template=sheet.text(sample,0xFFF0F0F0);
            template.setText(MinecraftColors.toSpannable(sample));
            template.setPadding(dp(10),dp(8),dp(10),dp(8));
            template.setBackgroundColor(0xFF16191E);
            template.setFocusable(true);
            template.setOnClickListener(v -> { draft.setText(sample);draft.setSelection(draft.length());draft.requestFocus(); });
        }
        LinearLayout templates=strip(sheet);
        var prefs=App.getPrefs(host);
        TextView saved=action(templates,R.string.motd_saved,() -> {
            draft.setText(prefs.getString("motd_template",""));
            draft.setSelection(draft.length());
            draft.requestFocus();
        });
        saved.setVisibility(prefs.contains("motd_template")?View.VISIBLE:View.GONE);
        action(templates,R.string.motd_favorite,() -> {
            prefs.edit().putString("motd_template",draft.getText().toString()).apply();
            saved.setVisibility(View.VISIBLE);
        });
        sheet.secondary(host.getString(R.string.sd_action_cancel),v -> sheet.sheet.dismiss());
        sheet.primary(host.getString(R.string.ai_apply),v -> {
            source.setText(draft.getText().toString());
            source.setSelection(source.length());
            sheet.sheet.dismiss();
        }).setId(R.id.motd_apply);
        sheet.showStyled();
    }
}
