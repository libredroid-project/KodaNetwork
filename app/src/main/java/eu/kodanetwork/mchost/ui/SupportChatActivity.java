/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY, without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import eu.kodanetwork.mchost.R;
import eu.kodanetwork.mchost.network.supabase.SupportApi;
import eu.kodanetwork.mchost.security.PraetorSecurity;
import eu.kodanetwork.mchost.util.AppLogger;
import eu.kodanetwork.mchost.util.Material3ThemeHelper;
import eu.kodanetwork.mchost.util.ThemeHelper;

/**
 * the support ticket chat: whatsapp style, bubbles floating over the mountain wallpaper
 * like the console panels float over the log.
 *
 * photos only on purpose, and every photo is scaled down to 1440px and re-encoded as
 * jpeg before it leaves the phone, so identifying a screenshot stays easy while the
 * bucket barely eats storage. viewing a photo runs through our own loader inside the
 * app, no browser hop and no external app touching the ticket image.
 *
 * tickets run on the device token like the personal chat, personal ones keep the
 * end to end encryption.
 */
public class SupportChatActivity extends AppCompatActivity implements OnlineFeatures.Listener {
    private boolean wasOffline;

    @Override public void onInternetChanged(boolean online) {
        if (online && wasOffline) setupE2EE();
        wasOffline = !online;
    }


    private static final int MAX_PHOTO_DIM = 1440;
    private static final int PHOTO_QUALITY = 82;

    private String ticketId;
    private String ticketTitle;
    private String ticketStatus;
    private String ticketType;
    private String myUuid;
    private String deviceToken;

    private RecyclerView rvChat;
    private ChatAdapter adapter;
    private EditText etMessage;
    private android.view.View inputPill;
    private android.animation.ValueAnimator sendFillAnim;
    private boolean sendFillRunning;
    private LinearLayout llAttachmentPreview;
    private TextView tvAttachmentName;
    private ImageView ivAttachmentPreview;
    private LinearLayout llChatEmpty;
    private com.airbnb.lottie.LottieAnimationView lottieWait;
    private LinearLayout llConnectionBar;
    private TextView tvChatSubtitle;
    private View llTopBar;
    private View llTopMenu;
    private View vMenuLine;
    private boolean topMenuOpen;

    /** E2EE key for personal tickets, null while not established or not needed. */
    private byte[] e2eeKey;
    /** true for personal (mental support) tickets: outgoing text gets encrypted. */
    private boolean e2eeTicket;

    private final List<JSONObject> messages = new ArrayList<>();
    private final List<JSONObject> pending = new ArrayList<>();
    private String failedText;
    private String failedAttachmentUrl;
    private boolean connectionProblem;
    private boolean firstLoadDone;
    private boolean userAtBottom = true;
    private String lastSeenStamp = "";

    private Uri selectedAttachmentUri;
    private String selectedAttachmentName;
    private String selectedAttachmentMime = "image/jpeg";
    private boolean viewOnce;
    private Runnable retryUpload;
    private TextView btnViewOnce;
    private long lastAttachmentSentAt;

    private final Handler pollHandler = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            loadMessages(false);
            pollHandler.postDelayed(this, 4000);
        }
    };

    private ActivityResultLauncher<Intent> photoPickerLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Material3ThemeHelper.applyTheme(this);
        super.onCreate(savedInstanceState);
        ThemeHelper.apply(this);
        setContentView(Material3ThemeHelper.isM3Enabled(this)
                ? R.layout.activity_support_chat_m3 : R.layout.activity_support_chat);

        ticketId = getIntent().getStringExtra("TICKET_ID");
        ticketTitle = getIntent().getStringExtra("TICKET_TITLE");
        ticketStatus = getIntent().getStringExtra("TICKET_STATUS");
        ticketType = getIntent().getStringExtra("TICKET_TYPE");
        myUuid = eu.kodanetwork.mchost.App.getPrefs(this).getString("app_uuid", null);
        deviceToken = eu.kodanetwork.mchost.App.getPrefs(this).getString("device_token", "");
        if (ticketId == null || myUuid == null) {
            finish();
            return;
        }
        e2eeTicket = "PERSONAL".equalsIgnoreCase(ticketType == null ? "" : ticketType);

        TextView tvTitle = findViewById(R.id.tv_chat_title);
        tvTitle.setText(ticketTitle != null && !ticketTitle.isEmpty()
                ? ticketTitle : getString(R.string.support_ticket_default_title));
        tvChatSubtitle = findViewById(R.id.tv_chat_subtitle);
        refreshSubtitle();

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        llTopBar = findViewById(R.id.ll_top_bar);
        llTopMenu = findViewById(R.id.ll_top_menu);
        vMenuLine = findViewById(R.id.v_menu_line);
        android.view.View more = findViewById(R.id.btn_more);
        if (more instanceof android.widget.ImageView icon)
            more.setOnClickListener(v -> HomeIconMotion.waveMore(icon,() -> toggleTopMenu(true)));
        else if (more != null) more.setOnClickListener(v -> toggleTopMenu(true));
        android.view.View menuBack = findViewById(R.id.btn_menu_back);
        if (menuBack != null) menuBack.setOnClickListener(v -> toggleTopMenu(false));
        android.view.View menuClose = findViewById(R.id.btn_menu_close);
        if (menuClose != null) menuClose.setOnClickListener(v -> {
            toggleTopMenu(false);
            requestClose();
        });
        android.view.View menuDownload = findViewById(R.id.btn_menu_download);
        if (menuDownload != null) menuDownload.setOnClickListener(v -> {
            toggleTopMenu(false);
            exportChat();
        });

        rvChat = findViewById(R.id.rv_chat);
        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        rvChat.setLayoutManager(layoutManager);
        rvChat.setItemAnimator(new DefaultItemAnimator());
        adapter = new ChatAdapter();
        rvChat.setAdapter(adapter);
        rvChat.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                // stick to the newest message only while the user is already at the bottom,
                // otherwise reading older messages would be yanked away by every poll
                userAtBottom = !recyclerView.canScrollVertically(1);
            }
        });

        etMessage = findViewById(R.id.et_message);
        inputPill = findViewById(R.id.ll_input_pill);
        if (inputPill != null) {
            inputPill.setBackgroundResource(R.drawable.bg_chat_input_idle);
        }
        etMessage.setOnFocusChangeListener((v, hasFocus) -> {
            if (!sendFillRunning) updateInputBackground();
        });
        llAttachmentPreview = findViewById(R.id.ll_attachment_preview);
        tvAttachmentName = findViewById(R.id.tv_attachment_name);
        ivAttachmentPreview = findViewById(R.id.iv_attachment_preview);
        btnViewOnce = findViewById(R.id.btn_view_once);
        if (btnViewOnce != null) btnViewOnce.setOnClickListener(v -> toggleViewOnce());
        llChatEmpty = findViewById(R.id.ll_chat_empty);
        lottieWait = findViewById(R.id.lottie_chat_wait);
        llConnectionBar = findViewById(R.id.ll_connection_bar);
        tvChatSubtitle = findViewById(R.id.tv_chat_subtitle);
        llConnectionBar.setOnClickListener(v -> {
            connectionProblem = false;
            llConnectionBar.setVisibility(View.GONE);
            loadMessages(true);
        });

        findViewById(R.id.btn_remove_attachment).setOnClickListener(v -> {
            clearPickedPhoto();
        });

        photoPickerLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    handlePickedAttachment(result.getData().getData());
                }
            }
        );
        mediaPermissionLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(),
            result -> {
                if (attachGrid == null || isFinishing()) return;
                if (hasMediaPermission()) {
                    loadGallery();
                    return;
                }
                boolean permanent = !result.isEmpty();
                for (String permission : result.keySet())
                    if (shouldShowRequestPermissionRationale(permission)) permanent = false;
                showPickerOptions(permanent);
            }
        );

        findViewById(R.id.btn_attach).setOnClickListener(v -> showAttachmentPicker());

        ImageButton send = findViewById(R.id.btn_send);
        send.setOnClickListener(v -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 20);
            sendCurrentInput();
        });
        etMessage.setOnEditorActionListener((v, actionId, event) -> {
            eu.kodanetwork.mchost.util.HapticUtil.forceVibrate(this, 20);
            sendCurrentInput();
            return true;
        });

        updateEmptyState();
        setupE2EE();
        loadMessages(true);
    }

    private void refreshSubtitle() {
        if (tvChatSubtitle == null) return;
        String state = ticketStatus == null || ticketStatus.isEmpty()
                ? "OPEN" : ticketStatus.toUpperCase(java.util.Locale.ROOT);
        String type = typeLabel();
        tvChatSubtitle.setText(type + " · " + state);
    }

    private String typeLabel() {
        String type = ticketType == null ? "" : ticketType.toUpperCase(java.util.Locale.ROOT);
        switch (type) {
            case "BUG":
                return getString(R.string.chat_type_bug);
            case "SERVER":
                return getString(R.string.chat_type_server);
            case "PERSONAL":
                return getString(R.string.chat_type_personal);
            case "UNBAN":
                return getString(R.string.chat_type_unban);
            default:
                return getString(R.string.chat_type_support);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (attachGrid != null && hasMediaPermission()) loadGallery();
        // warm system bars like the sheets, not the plain black the platform picks
        Window window = getWindow();
        // android 15 ignores the bar colours, so the window behind the bars is warm too
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF241C18));
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setNavigationBarContrastEnforced(false);
        }
        androidx.core.view.WindowInsetsControllerCompat controller =
                androidx.core.view.WindowCompat.getInsetsController(window, window.getDecorView());
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);
        // the global insets listener from App runs after onCreate, so this one is applied
        // here on purpose: keyboard padding on the whole screen, like the personal chat
        View root = findViewById(R.id.support_chat_root);
        if (root != null) {
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
                androidx.core.graphics.Insets ime =
                        insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
                androidx.core.graphics.Insets bars =
                        insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
                // the status bar stays transparent: a spacer pushes the black bar below it
                View spacer = findViewById(R.id.status_bar_spacer);
                if (spacer != null && spacer.getLayoutParams().height != bars.top) {
                    spacer.getLayoutParams().height = bars.top;
                    spacer.setLayoutParams(spacer.getLayoutParams());
                }
                // the nav bar also stays transparent: the input floats above it
                int bottom = Math.max(ime.bottom, bars.bottom);
                View inputBar = findViewById(R.id.ll_input_bar);
                if (inputBar != null) {
                    ViewGroup.MarginLayoutParams lp =
                            (ViewGroup.MarginLayoutParams) inputBar.getLayoutParams();
                    if (lp.bottomMargin != bottom) {
                        lp.bottomMargin = bottom;
                        inputBar.setLayoutParams(lp);
                    }
                }
                if (rvChat != null) {
                    rvChat.setPadding(rvChat.getPaddingLeft(), rvChat.getPaddingTop(),
                            rvChat.getPaddingRight(), dp(96) + bottom);
                }
                v.setPadding(0, 0, 0, 0);
                return androidx.core.view.WindowInsetsCompat.CONSUMED;
            });
            root.requestApplyInsets();
        }
        pollHandler.postDelayed(poll, 4000);
    }

    @Override
    protected void onPause() {
        pollHandler.removeCallbacks(poll);
        super.onPause();
    }

    /**
     * Personal tickets stay end to end encrypted (same mechanics as the personal chat):
     * our public key goes up once, the admin key comes back and both sides derive the
     * same shared secret. Regular support tickets stay readable plaintext so the web
     * panel can show them.
     */
    private void setupE2EE() {
        if (!OnlineFeatures.available(this)) return;
        new Thread(() -> {
            try {
                String pub = eu.kodanetwork.mchost.util.E2EE.ensureKeyPair(this);
                if (pub != null && !eu.kodanetwork.mchost.util.E2EE.isUploaded(this)) {
                    JSONObject body = new JSONObject();
                    body.put("p_app_uuid", myUuid);
                    body.put("p_device_token", deviceToken);
                    body.put("p_public_key", pub);
                    SupportApi.makeSupabaseRequest("rest/v1/rpc/rpc_set_my_public_key",
                            "POST", body.toString(), null);
                    eu.kodanetwork.mchost.util.E2EE.markUploaded(this);
                }
                JSONObject body = new JSONObject();
                body.put("p_ticket_id", ticketId);
                body.put("p_reporter_uuid", myUuid);
                body.put("p_device_token", deviceToken);
                String response = SupportApi.makeSupabaseRequest(
                        "rest/v1/rpc/rpc_get_chat_peer_key", "POST", body.toString(), null);
                String peerKey = response.replace("\"", "").trim();
                if (!peerKey.isEmpty() && !peerKey.startsWith("{")) {
                    byte[] shared = eu.kodanetwork.mchost.util.E2EE.sharedKey(this, peerKey);
                    if (shared != null) runOnUiThread(() -> {
                        e2eeKey = shared;
                        adapter.notifyDataSetChanged();
                    });
                }
            } catch (Exception e) {
                // without the peer key the chat still works, personal ones just stay locked
                AppLogger.log("KodaSupport", "peer key failed: " + e.getMessage());
            }
        }, "KodaE2EEAdmin").start();
    }

    private static final long MAX_ATTACHMENT = 5L * 1024L * 1024L;

    /** telegram style source picker instead of dropping the user into the system picker. */
    private FrameLayout attachOverlay;
    private LinearLayout attachPanel;
    private com.google.android.material.bottomsheet.BottomSheetBehavior<LinearLayout> attachSheetBehavior;
    private Runnable attachAfterClose;
    private RecyclerView attachGrid;
    private MediaAdapter attachMediaAdapter;
    private FileAdapter attachFileAdapter;
    private boolean attachFilesMode;
    private ActivityResultLauncher<String[]> mediaPermissionLauncher;
    private final android.util.LruCache<String, Bitmap> mediaThumbs =
            new android.util.LruCache<>(60);

    private TextView attachTitle;

    private void showAttachmentPicker() {
        if (attachOverlay != null) return;
        if (etMessage != null) {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(etMessage.getWindowToken(), 0);
            etMessage.clearFocus();
        }
        ViewGroup root = findViewById(R.id.support_chat_root);
        root.postDelayed(() -> {
            if (isFinishing()) return;
            Bitmap shot = blurSnapshot(root);
            FrameLayout overlay = new FrameLayout(this);
            androidx.coordinatorlayout.widget.CoordinatorLayout coordinator =
                    new androidx.coordinatorlayout.widget.CoordinatorLayout(this);
            if (shot != null) {
                ImageView background = new ImageView(this);
                background.setImageBitmap(shot);
                background.setScaleType(ImageView.ScaleType.CENTER_CROP);
                coordinator.addView(background, new androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            View dim = new View(this);
            dim.setBackgroundColor(0x66000000);
            dim.setOnClickListener(v -> closeAttachmentMenu());
            coordinator.addView(dim, new androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            final LinearLayout sheet = new LinearLayout(this);
            sheet.setOrientation(LinearLayout.VERTICAL);
            sheet.setBackgroundResource(R.drawable.bg_attach_sheet);
            sheet.setClipToOutline(true);

            View handle = new View(this);
            GradientDrawable handleBg = new GradientDrawable();
            handleBg.setColor(0xFF4A4038);
            handleBg.setCornerRadius(dp(2));
            handle.setBackground(handleBg);
            LinearLayout.LayoutParams handleParams =
                    new LinearLayout.LayoutParams(dp(36), dp(4));
            handleParams.gravity = Gravity.CENTER_HORIZONTAL;
            handleParams.topMargin = dp(8);
            sheet.addView(handle, handleParams);

            LinearLayout header = new LinearLayout(this);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(dp(18), dp(2), dp(12), dp(2));
            attachTitle = new TextView(this);
            attachTitle.setText(getString(R.string.chat_pick_gallery));
            attachTitle.setTextColor(0xFFF0F0F0);
            attachTitle.setTextSize(16f);
            attachTitle.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(
                    this, R.font.font_koda), android.graphics.Typeface.BOLD);
            header.addView(attachTitle, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            ImageButton close = new ImageButton(this);
            android.util.TypedValue closeRipple = new android.util.TypedValue();
            getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, closeRipple, true);
            close.setBackgroundResource(closeRipple.resourceId);
            close.setImageResource(R.drawable.ic_close_custom);
            close.setColorFilter(0xFFB7AE9F);
            close.setPadding(dp(8), dp(8), dp(8), dp(8));
            close.setOnClickListener(v -> closeAttachmentMenu());
            header.addView(close, new LinearLayout.LayoutParams(dp(38), dp(38)));
            sheet.addView(header);

            attachGrid = new RecyclerView(this);
            attachGrid.setLayoutManager(new androidx.recyclerview.widget.GridLayoutManager(this, 3));
            attachGrid.setPadding(dp(2), dp(4), dp(2), dp(120));
            attachGrid.setClipToPadding(false);
            attachMediaAdapter = new MediaAdapter();
            attachGrid.setAdapter(attachMediaAdapter);
            sheet.addView(attachGrid, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            final java.util.List<View> items = new java.util.ArrayList<>();
            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setBackgroundResource(R.drawable.bg_attach_bottom_bar);
            row.setPadding(0, dp(10), 0, dp(32));
            row.addView(attachTabItem(R.drawable.ic_attach_photo, getString(R.string.chat_pick_gallery),
                    this::showMediaTab, items),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(attachTabItem(R.drawable.ic_attach_file, getString(R.string.chat_pick_file),
                    this::showFilesTab, items),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(attachItem(R.drawable.ic_attach_log, getString(R.string.chat_pick_log),
                    this::showServerLogPicker, items),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams sheetParams =
                    new androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            final com.google.android.material.bottomsheet.BottomSheetBehavior<LinearLayout> behavior =
                    new com.google.android.material.bottomsheet.BottomSheetBehavior<>();
            sheetParams.setBehavior(behavior);
            coordinator.addView(sheet, sheetParams);

            // the category bar stays on the screen bottom while the sheet slides
            androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams barParams =
                    new androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            barParams.gravity = Gravity.BOTTOM;
            coordinator.addView(row, barParams);
            overlay.addView(coordinator, matchParent());
            root.addView(overlay, matchParent());
            attachOverlay = overlay;
            attachPanel = sheet;
            attachSheetBehavior = behavior;

            behavior.setPeekHeight(dp(300));
            behavior.setFitToContents(false);
            behavior.setHalfExpandedRatio(0.74f);
            behavior.setExpandedOffset(dp(24));
            behavior.setSkipCollapsed(true);
            behavior.setHideable(true);
            behavior.addBottomSheetCallback(new com.google.android.material.bottomsheet
                    .BottomSheetBehavior.BottomSheetCallback() {
                @Override
                public void onStateChanged(@NonNull View bottomSheet, int newState) {
                    if (newState == com.google.android.material.bottomsheet
                            .BottomSheetBehavior.STATE_HIDDEN) {
                        finishAttachmentClose();
                    }
                }

                @Override
                public void onSlide(@NonNull View bottomSheet, float slideOffset) {
                    float visible = Math.max(0f, Math.min(1f, slideOffset));
                    dim.setAlpha(visible);
                    row.setAlpha(visible);
                    if (shot != null) {
                        View bg = coordinator.getChildAt(0);
                        if (bg != null) bg.setAlpha(visible);
                    }
                }
            });
            sheet.post(() -> behavior.setState(
                    com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_HALF_EXPANDED));

            if (hasMediaPermission()) loadGallery();
            else showAttachPermissionDialog();

            View attach = findViewById(R.id.btn_attach);
            if (attach != null) {
                attach.animate().rotation(45f).setDuration(220)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
            }
        }, 180);
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private void closeAttachmentMenu() {
        closeAttachmentMenu(null);
    }

    private void closeAttachmentMenu(Runnable after) {
        attachAfterClose = after;
        if (attachSheetBehavior != null) {
            attachSheetBehavior.setState(
                    com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_HIDDEN);
        } else {
            finishAttachmentClose();
        }
    }

    private void finishAttachmentClose() {
        FrameLayout overlay = attachOverlay;
        attachOverlay = null;
        attachPanel = null;
        attachSheetBehavior = null;
        attachGrid = null;
        attachMediaAdapter = null;
        attachFileAdapter = null;
        attachFilesMode = false;
        if (overlay != null) {
            ViewGroup parent = (ViewGroup) overlay.getParent();
            if (parent != null) parent.removeView(overlay);
        }
        View attach = findViewById(R.id.btn_attach);
        if (attach != null) attach.animate().rotation(0f).setDuration(150).start();
        Runnable after = attachAfterClose;
        attachAfterClose = null;
        if (after != null) after.run();
    }

    private void showAttachmentPickerOld() {
        if (attachOverlay != null) return;
        if (etMessage != null) {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(etMessage.getWindowToken(), 0);
            etMessage.clearFocus();
        }
        ViewGroup root = findViewById(R.id.support_chat_root);
        root.postDelayed(() -> {
            if (isFinishing()) return;
            Bitmap shot = blurSnapshot(root);
            final FrameLayout overlay = new FrameLayout(this);
            if (shot != null) {
                ImageView background = new ImageView(this);
                background.setImageBitmap(shot);
                background.setScaleType(ImageView.ScaleType.CENTER_CROP);
                overlay.addView(background, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            View dim = new View(this);
            dim.setBackgroundColor(0x66000000);
            dim.setOnClickListener(v -> closeAttachmentMenu());
            overlay.addView(dim, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            final LinearLayout panel = new LinearLayout(this);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setBackgroundResource(R.drawable.bg_chat_attach_menu);
            panel.setPadding(dp(10), dp(4), dp(10), dp(10));
            panel.setClickable(true);

            LinearLayout header = new LinearLayout(this);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = new TextView(this);
            title.setText(getString(R.string.chat_attachment));
            title.setTextColor(0xFFB7AE9F);
            title.setTextSize(10f);
            title.setLetterSpacing(0.08f);
            title.setPadding(dp(8), 0, dp(8), 0);
            header.addView(title, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            ImageButton close = new ImageButton(this);
            android.util.TypedValue closeRipple = new android.util.TypedValue();
            getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, closeRipple, true);
            close.setBackgroundResource(closeRipple.resourceId);
            close.setImageResource(R.drawable.ic_close_custom);
            close.setColorFilter(0xFFB7AE9F);
            close.setPadding(dp(8), dp(8), dp(8), dp(8));
            close.setOnClickListener(v -> closeAttachmentMenu());
            header.addView(close, new LinearLayout.LayoutParams(dp(36), dp(36)));
            panel.addView(header);

            // the gallery is the first thing telegram shows, not a menu of choices
            attachGrid = new RecyclerView(this);
            attachGrid.setLayoutManager(new androidx.recyclerview.widget.GridLayoutManager(this, 3));
            attachGrid.setPadding(dp(2), dp(2), dp(2), dp(2));
            attachGrid.setClipToPadding(false);
            attachMediaAdapter = new MediaAdapter();
            attachGrid.setAdapter(attachMediaAdapter);
            panel.addView(attachGrid, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(248)));

            final java.util.List<View> items = new java.util.ArrayList<>();
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(attachTabItem(R.drawable.ic_attach_photo, getString(R.string.chat_pick_gallery),
                    this::showMediaTab, items),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(attachTabItem(R.drawable.ic_attach_file, getString(R.string.chat_pick_file),
                    this::showFilesTab, items),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(attachItem(R.drawable.ic_attach_log, getString(R.string.chat_pick_log),
                    this::showServerLogPicker, items),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            panel.addView(row);

            FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM);
            panelParams.setMargins(dp(8), 0, dp(8), dp(16));
            overlay.addView(panel, panelParams);
            overlay.setAlpha(0f);
            root.addView(overlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            attachOverlay = overlay;
            attachPanel = panel;
            if (hasMediaPermission()) loadGallery();
            else showAttachPermissionDialog();

            overlay.animate().alpha(1f).setDuration(170).start();
            panel.setTranslationY(dp(90));
            panel.setScaleX(0.96f);
            panel.setScaleY(0.96f);
            panel.animate().translationY(0f).scaleX(1f).scaleY(1f)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.05f))
                    .setDuration(300).start();
            for (int i = 0; i < items.size(); i++) {
                View item = items.get(i);
                item.setScaleX(0.5f);
                item.setScaleY(0.5f);
                item.setAlpha(0f);
                item.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setStartDelay(70 + i * 35)
                        .setDuration(230)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(2f))
                        .start();
            }
            View attach = findViewById(R.id.btn_attach);
            if (attach != null) {
                attach.animate().rotation(45f).setDuration(220)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
            }
        }, 180);
    }

    private void closeAttachmentMenuOld() {
        closeAttachmentMenuOld(null);
    }

    private void closeAttachmentMenuOld(Runnable after) {
        final FrameLayout overlay = attachOverlay;
        final LinearLayout panel = attachPanel;
        attachOverlay = null;
        attachPanel = null;
        attachGrid = null;
        attachMediaAdapter = null;
        attachFileAdapter = null;
        attachFilesMode = false;
        if (overlay == null) {
            if (after != null) after.run();
            return;
        }
        if (panel != null) {
            panel.animate().translationY(dp(70)).alpha(0f).setDuration(160).start();
        }
        overlay.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            ViewGroup parent = (ViewGroup) overlay.getParent();
            if (parent != null) parent.removeView(overlay);
            View attach = findViewById(R.id.btn_attach);
            if (attach != null) attach.animate().rotation(0f).setDuration(150).start();
            if (after != null) after.run();
        }).start();
    }

    private View attachItem(int iconRes, String label, Runnable action,
                            java.util.List<View> items) {
        return attachItem(iconRes, label, action, items, true);
    }

    private View attachTabItem(int iconRes, String label, Runnable action,
                               java.util.List<View> items) {
        return attachItem(iconRes, label, action, items, false);
    }

    private View attachItem(int iconRes, String label, Runnable action,
                            java.util.List<View> items, boolean closeOnClick) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setPadding(dp(2), dp(8), dp(2), dp(6));
        android.util.TypedValue ripple = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        item.setBackgroundResource(ripple.resourceId);

        ImageView circle = new ImageView(this);
        circle.setBackgroundResource(R.drawable.bg_attach_circle);
        circle.setImageResource(iconRes);
        circle.setColorFilter(0xFFFFFFFF);
        circle.setPadding(dp(15), dp(15), dp(15), dp(15));
        item.addView(circle, new LinearLayout.LayoutParams(dp(54), dp(54)));

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextColor(0xFFE8E0D8);
        text.setTextSize(11f);
        text.setGravity(Gravity.CENTER);
        text.setMaxLines(2);
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(6);
        item.addView(text, tp);

        item.setOnClickListener(v -> {
            if (closeOnClick) closeAttachmentMenu(action);
            else action.run();
        });
        items.add(item);
        return item;
    }

    private boolean hasMediaPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(android.Manifest.permission.READ_MEDIA_VIDEO)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED
                    || (Build.VERSION.SDK_INT >= 34
                    && checkSelfPermission(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED);
        }
        return checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void showPickerOptions(boolean settings) {
        eu.kodanetwork.mchost.util.KodaSheet sheet = eu.kodanetwork.mchost.util.KodaSheet.create(
                this, getString(R.string.attach_perm_title), getString(R.string.tool_picker_info));
        sheet.primary(getString(R.string.tool_picker), v -> {
            sheet.sheet.dismiss();
            launchPicker("*/*", new String[]{"image/*","video/*"});
        });
        if (settings) sheet.secondary(getString(R.string.tool_open_settings), v -> {
            sheet.sheet.dismiss();
            Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            try { startActivity(intent); }
            catch (android.content.ActivityNotFoundException ignored) { showPickerOptions(false); }
        });
        sheet.showStyled();
    }

    private void showAttachPermissionDialog() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.attach_perm_title)
                .setMessage(R.string.attach_perm_message)
                .setPositiveButton(R.string.attach_perm_allow,
                        (d, w) -> requestMediaPermissions())
                .setNegativeButton(R.string.attach_perm_later, null)
                .show();
    }

    private void requestMediaPermissions() {
        if (mediaPermissionLauncher == null) return;
        String[] permissions;
        if (Build.VERSION.SDK_INT >= 34) {
            permissions = new String[]{
                    android.Manifest.permission.READ_MEDIA_IMAGES,
                    android.Manifest.permission.READ_MEDIA_VIDEO,
                    android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        } else if (Build.VERSION.SDK_INT >= 33) {
            permissions = new String[]{
                    android.Manifest.permission.READ_MEDIA_IMAGES,
                    android.Manifest.permission.READ_MEDIA_VIDEO};
        } else {
            permissions = new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE};
        }
        mediaPermissionLauncher.launch(permissions);
    }

    private void loadGallery() {
        if (!OnlineFeatures.available(this)) return;
        final MediaAdapter adapter = attachMediaAdapter;
        if (adapter == null) return;
        new Thread(() -> {
            java.util.List<MediaItem> found = queryMedia();
            runOnUiThread(() -> {
                if (attachMediaAdapter == adapter) adapter.setItems(found);
            });
        }, "KodaGallery").start();
    }

    private java.util.List<MediaItem> queryMedia() {
        if (Build.VERSION.SDK_INT < 29) return queryMediaLegacy();
        java.util.List<MediaItem> out = new java.util.ArrayList<>();
        Uri files = android.provider.MediaStore.Files.getContentUri("external");
        String[] projection = {
                android.provider.MediaStore.Files.FileColumns._ID,
                android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE,
                android.provider.MediaStore.Files.FileColumns.DATE_ADDED};
        String selection = android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE
                + " IN (" + android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
                + "," + android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")";
        String sort = android.provider.MediaStore.Files.FileColumns.DATE_ADDED + " DESC";
        try (android.database.Cursor cursor = getContentResolver().query(
                files, projection, selection, null, sort)) {
            if (cursor == null) return out;
            int idCol = cursor.getColumnIndexOrThrow(
                    android.provider.MediaStore.Files.FileColumns._ID);
            int typeCol = cursor.getColumnIndexOrThrow(
                    android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE);
            while (cursor.moveToNext() && out.size() < 60) {
                long id = cursor.getLong(idCol);
                boolean video = cursor.getInt(typeCol)
                        == android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO;
                Uri base = video
                        ? android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        : android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                out.add(new MediaItem(android.content.ContentUris.withAppendedId(base, id), id, video));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private java.util.List<MediaItem> queryMediaLegacy() {
        java.util.List<MediaItem> out = new java.util.ArrayList<>();
        addLegacyMedia(out, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false);
        addLegacyMedia(out, android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true);
        return out;
    }

    private void addLegacyMedia(java.util.List<MediaItem> out, Uri base, boolean video) {
        try (android.database.Cursor cursor = getContentResolver().query(base,
                new String[]{android.provider.MediaStore.MediaColumns._ID},
                null, null, android.provider.MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
            if (cursor == null) return;
            int idCol = cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns._ID);
            while (cursor.moveToNext() && out.size() < 60) {
                long id = cursor.getLong(idCol);
                out.add(new MediaItem(android.content.ContentUris.withAppendedId(base, id), id, video));
            }
        } catch (Exception ignored) {
        }
    }

    private void loadMediaThumb(MediaItem item, ImageView target) {
        String key = item.uri.toString();
        target.setTag(key);
        Bitmap cached = mediaThumbs.get(key);
        if (cached != null) {
            target.setImageBitmap(cached);
            return;
        }
        target.setImageDrawable(null);
        new Thread(() -> {
            Bitmap bitmap = null;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    bitmap = getContentResolver().loadThumbnail(item.uri,
                            new android.util.Size(300, 300), null);
                } else if (item.video) {
                    bitmap = android.provider.MediaStore.Video.Thumbnails.getThumbnail(
                            getContentResolver(), item.id,
                            android.provider.MediaStore.Video.Thumbnails.MINI_KIND, null);
                } else {
                    bitmap = android.provider.MediaStore.Images.Thumbnails.getThumbnail(
                            getContentResolver(), item.id,
                            android.provider.MediaStore.Images.Thumbnails.MINI_KIND, null);
                }
            } catch (Exception ignored) {
            }
            if (bitmap == null) return;
            final Bitmap thumb = bitmap;
            mediaThumbs.put(key, thumb);
            runOnUiThread(() -> {
                if (key.equals(target.getTag())) target.setImageBitmap(thumb);
            });
        }, "KodaGalleryThumb").start();
    }

    private static class MediaItem {
        final Uri uri;
        final long id;
        final boolean video;

        MediaItem(Uri uri, long id, boolean video) {
            this.uri = uri;
            this.id = id;
            this.video = video;
        }
    }

    private class MediaAdapter extends RecyclerView.Adapter<MediaAdapter.Holder> {
        private final java.util.List<MediaItem> items = new java.util.ArrayList<>();

        void setItems(java.util.List<MediaItem> fresh) {
            items.clear();
            items.addAll(fresh);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            SquareFrame frame = new SquareFrame(SupportChatActivity.this);
            ImageView image = new ImageView(SupportChatActivity.this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setClipToOutline(true);
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(0xFF1F1F1F);
            shape.setCornerRadius(dp(10));
            image.setBackground(shape);
            FrameLayout.LayoutParams imageParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            imageParams.setMargins(dp(2), dp(2), dp(2), dp(2));
            frame.addView(image, imageParams);

            TextView play = new TextView(SupportChatActivity.this);
            play.setText("\u25B6");
            play.setTextColor(0xFFFFFFFF);
            play.setTextSize(12f);
            play.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);
            play.setVisibility(View.GONE);
            FrameLayout.LayoutParams playParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.START);
            playParams.setMargins(dp(8), 0, 0, dp(6));
            frame.addView(play, playParams);
            return new Holder(frame, image, play);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            MediaItem item = items.get(position);
            holder.play.setVisibility(item.video ? View.VISIBLE : View.GONE);
            loadMediaThumb(item, holder.image);
            holder.itemView.setOnClickListener(v -> closeAttachmentMenu(
                    () -> handlePickedAttachment(item.uri)));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        class Holder extends RecyclerView.ViewHolder {
            final ImageView image;
            final TextView play;

            Holder(View view, ImageView image, TextView play) {
                super(view);
                this.image = image;
                this.play = play;
            }
        }
    }

    private static class SquareFrame extends FrameLayout {
        SquareFrame(android.content.Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            super.onMeasure(widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY));
        }
    }

    private void showMediaTab() {
        attachFilesMode = false;
        if (attachTitle != null) attachTitle.setText(getString(R.string.chat_pick_gallery));
        if (attachGrid == null) return;
        attachGrid.setLayoutManager(new androidx.recyclerview.widget.GridLayoutManager(this, 3));
        if (attachMediaAdapter == null) attachMediaAdapter = new MediaAdapter();
        attachGrid.setAdapter(attachMediaAdapter);
        if (hasMediaPermission()) loadGallery();
    }

    private void showFilesTab() {
        attachFilesMode = true;
        if (attachTitle != null) attachTitle.setText(getString(R.string.chat_pick_file));
        if (attachGrid == null) return;
        attachGrid.setLayoutManager(new LinearLayoutManager(this));
        if (attachFileAdapter == null) attachFileAdapter = new FileAdapter();
        attachGrid.setAdapter(attachFileAdapter);
        loadFiles();
    }

    private void loadFiles() {
        if (!OnlineFeatures.available(this)) return;
        final FileAdapter adapter = attachFileAdapter;
        if (adapter == null) return;
        new Thread(() -> {
            java.util.List<FileItem> found = queryFiles();
            runOnUiThread(() -> {
                if (attachFileAdapter == adapter) adapter.setItems(found);
            });
        }, "KodaFiles").start();
    }

    private java.util.List<FileItem> queryFiles() {
        java.util.List<FileItem> out = new java.util.ArrayList<>();
        Uri base = android.provider.MediaStore.Files.getContentUri("external");
        String[] projection;
        String selection = null;
        if (Build.VERSION.SDK_INT >= 29) {
            projection = new String[]{
                    android.provider.MediaStore.Files.FileColumns._ID,
                    android.provider.MediaStore.Files.FileColumns.DISPLAY_NAME,
                    android.provider.MediaStore.Files.FileColumns.SIZE,
                    android.provider.MediaStore.Files.FileColumns.MIME_TYPE};
            selection = android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE
                    + " NOT IN (" + android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
                    + "," + android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")";
        } else {
            projection = new String[]{
                    android.provider.MediaStore.Files.FileColumns._ID,
                    android.provider.MediaStore.Files.FileColumns.DISPLAY_NAME,
                    android.provider.MediaStore.Files.FileColumns.SIZE};
        }
        String sort = android.provider.MediaStore.Files.FileColumns.DATE_ADDED + " DESC";
        try (android.database.Cursor cursor = getContentResolver().query(
                base, projection, selection, null, sort)) {
            if (cursor == null) return out;
            int idCol = cursor.getColumnIndexOrThrow(
                    android.provider.MediaStore.Files.FileColumns._ID);
            int nameCol = cursor.getColumnIndexOrThrow(
                    android.provider.MediaStore.Files.FileColumns.DISPLAY_NAME);
            int sizeCol = cursor.getColumnIndexOrThrow(
                    android.provider.MediaStore.Files.FileColumns.SIZE);
            while (cursor.moveToNext() && out.size() < 100) {
                String display = cursor.getString(nameCol);
                if (display == null) continue;
                long id = cursor.getLong(idCol);
                String mime = Build.VERSION.SDK_INT >= 29
                        ? normalizeMime(cursor.getString(3), display)
                        : normalizeMime(guessMime(display), display);
                long size = cursor.getLong(sizeCol);
                if (mime == null || size > MAX_ATTACHMENT) continue;
                out.add(new FileItem(android.content.ContentUris.withAppendedId(base, id),
                        display, size));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static class FileItem {
        final Uri uri;
        final String name;
        final long size;

        FileItem(Uri uri, String name, long size) {
            this.uri = uri;
            this.name = name;
            this.size = size;
        }
    }

    private class FileAdapter extends RecyclerView.Adapter<FileAdapter.Holder> {
        private final java.util.List<FileItem> items = new java.util.ArrayList<>();

        void setItems(java.util.List<FileItem> fresh) {
            items.clear();
            items.addAll(fresh);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LinearLayout row = new LinearLayout(SupportChatActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(9), dp(10), dp(9));
            android.util.TypedValue ripple = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            row.setBackgroundResource(ripple.resourceId);

            ImageView icon = new ImageView(SupportChatActivity.this);
            icon.setBackgroundResource(R.drawable.bg_attach_circle);
            icon.setImageResource(R.drawable.ic_attach_file);
            icon.setColorFilter(0xFFFFFFFF);
            icon.setPadding(dp(9), dp(9), dp(9), dp(9));
            row.addView(icon, new LinearLayout.LayoutParams(dp(38), dp(38)));

            LinearLayout texts = new LinearLayout(SupportChatActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(10), 0, 0, 0);
            TextView name = new TextView(SupportChatActivity.this);
            name.setTextColor(0xFFF0F0F0);
            name.setTextSize(13f);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            texts.addView(name);
            TextView size = new TextView(SupportChatActivity.this);
            size.setTextColor(0xFF9A9A9A);
            size.setTextSize(10f);
            texts.addView(size);
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return new Holder(row, name, size);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            if (position == 0) {
                holder.name.setText(getString(R.string.chat_browse_files));
                holder.size.setText("");
                holder.itemView.setOnClickListener(v -> closeAttachmentMenu(
                        () -> launchPicker("*/*", null)));
                return;
            }
            FileItem item = items.get(position - 1);
            holder.name.setText(item.name);
            holder.size.setText(item.size <= 0 ? "" : formatSize(item.size));
            holder.itemView.setOnClickListener(v -> closeAttachmentMenu(
                    () -> handlePickedAttachment(item.uri)));
        }

        @Override
        public int getItemCount() {
            return items.size() + 1;
        }

        class Holder extends RecyclerView.ViewHolder {
            final TextView name;
            final TextView size;

            Holder(View view, TextView name, TextView size) {
                super(view);
                this.name = name;
                this.size = size;
            }
        }
    }

    private String formatSize(long bytes) {
        if (bytes >= 1024 * 1024) return (bytes / (1024 * 1024)) + " MB";
        return Math.max(1, bytes / 1024) + " KB";
    }

    /** no file picker for logs: the app knows its servers, so it lists them. */
    private void showServerLogPicker() {
        java.util.List<eu.kodanetwork.mchost.model.ServerInstance> servers =
                eu.kodanetwork.mchost.model.ServerRepo.get(this).all();
        if (servers.isEmpty()) {
            Toast.makeText(this, getString(R.string.chat_no_servers), Toast.LENGTH_SHORT).show();
            return;
        }
        final LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(R.drawable.bg_chat_attach_menu);
        panel.setPadding(dp(6), dp(6), dp(6), dp(6));
        final android.widget.PopupWindow[] popup = new android.widget.PopupWindow[1];

        TextView title = new TextView(this);
        title.setText(getString(R.string.chat_pick_log));
        title.setTextColor(0xFFB7AE9F);
        title.setTextSize(10f);
        title.setPadding(dp(12), dp(4), dp(12), dp(4));
        panel.addView(title);

        for (eu.kodanetwork.mchost.model.ServerInstance server : servers) {
            File log = latestLog(server);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(12), dp(9), dp(12), dp(9));
            android.util.TypedValue ripple = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            row.setBackgroundResource(ripple.resourceId);

            TextView name = new TextView(this);
            name.setText(server.getName());
            name.setTextColor(0xFFF0F0F0);
            name.setTextSize(14f);
            row.addView(name);

            TextView info = new TextView(this);
            info.setText(log == null ? getString(R.string.chat_no_log)
                    : "latest.log · " + (log.length() / 1024) + " KB");
            info.setTextColor(0xFF9A9A9A);
            info.setTextSize(10f);
            row.addView(info);

            row.setOnClickListener(v -> {
                if (popup[0] != null) popup[0].dismiss();
                selectServerLog(server);
            });
            panel.addView(row);
        }

        int width = dp(300);
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int panelHeight = panel.getMeasuredHeight();
        android.widget.PopupWindow window = new android.widget.PopupWindow(panel, width,
                ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup[0] = window;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setOutsideTouchable(true);
        window.setElevation(dp(14));
        View inputBar = findViewById(R.id.ll_input_bar);
        View root = findViewById(R.id.support_chat_root);
        root.postDelayed(() -> {
            if (isFinishing() || inputBar == null) return;
            int[] location = new int[2];
            inputBar.getLocationOnScreen(location);
            window.showAtLocation(getWindow().getDecorView(), Gravity.NO_GRAVITY,
                    dp(8), location[1] - panelHeight - dp(8));
            panel.setPivotX(0.5f);
            panel.setPivotY(panelHeight);
            panel.setScaleX(0.8f);
            panel.setScaleY(0.8f);
            panel.setAlpha(0f);
            panel.setTranslationY(dp(22));
            panel.animate().scaleX(1f).scaleY(1f).alpha(1f).translationY(0f)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.05f))
                    .setDuration(240).start();
        }, 160);
    }

    private File latestLog(eu.kodanetwork.mchost.model.ServerInstance server) {
        File dir = new File(server.getServerDir(), "logs");
        File latest = new File(dir, "latest.log");
        if (latest.exists()) return latest;
        File[] logs = dir.listFiles((d, n) -> n.endsWith(".log"));
        if (logs == null || logs.length == 0) return null;
        java.util.Arrays.sort(logs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return logs[0];
    }

    private void selectServerLog(eu.kodanetwork.mchost.model.ServerInstance server) {
        File log = latestLog(server);
        if (log == null) {
            Toast.makeText(this, getString(R.string.chat_no_log), Toast.LENGTH_SHORT).show();
            return;
        }
        if (log.length() > MAX_ATTACHMENT) {
            Toast.makeText(this, getString(R.string.chat_file_too_large), Toast.LENGTH_SHORT).show();
            return;
        }
        selectedAttachmentUri = Uri.fromFile(log);
        selectedAttachmentName = server.getName() + "-latest.log";
        selectedAttachmentMime = "text/plain";
        viewOnce = false;
        if (btnViewOnce != null) btnViewOnce.setTextColor(0xFFB7AE9F);
        tvAttachmentName.setText(selectedAttachmentName);
        llAttachmentPreview.setVisibility(View.VISIBLE);
        ivAttachmentPreview.setImageResource(R.drawable.ic_attach_log);
        ivAttachmentPreview.setColorFilter(0xFFB7AE9F);
        ivAttachmentPreview.setPadding(dp(10), dp(10), dp(10), dp(10));
    }

    private void launchPicker(String type, String[] mimeTypes) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(type);
        if (mimeTypes != null) intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);
        photoPickerLauncher.launch(intent);
    }

    private void handlePickedAttachment(Uri uri) {
        if (uri == null) return;
        String name = queryName(uri);
        long size = querySize(uri);
        String mime = getContentResolver().getType(uri);
        if (mime == null) mime = guessMime(name);
        mime = normalizeMime(mime, name);
        if (mime == null) {
            Toast.makeText(this, getString(R.string.chat_file_type), Toast.LENGTH_SHORT).show();
            return;
        }
        boolean image = mime.startsWith("image/");
        if (!image && size > MAX_ATTACHMENT) {
            Toast.makeText(this, getString(R.string.chat_file_too_large), Toast.LENGTH_SHORT).show();
            return;
        }
        selectedAttachmentUri = uri;
        selectedAttachmentName = name == null || name.isEmpty() ? "attachment" : name;
        selectedAttachmentMime = mime;
        viewOnce = false;
        if (btnViewOnce != null) btnViewOnce.setTextColor(0xFFB7AE9F);
        tvAttachmentName.setText(selectedAttachmentName);
        llAttachmentPreview.setVisibility(View.VISIBLE);
        if (image) {
            ivAttachmentPreview.clearColorFilter();
            ivAttachmentPreview.setPadding(0, 0, 0, 0);
            showPickedPhotoPreview(uri);
        } else {
            ivAttachmentPreview.setImageResource(R.drawable.ic_attach_custom);
            ivAttachmentPreview.setColorFilter(0xFFB7AE9F);
            ivAttachmentPreview.setPadding(dp(10), dp(10), dp(10), dp(10));
        }
    }

    private String queryName(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
        }
        return null;
    }

    private long querySize(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getLong(0);
        } catch (Exception ignored) {
        }
        return -1;
    }

    private String guessMime(String name) {
        if (name == null) return null;
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mov")) return "video/quicktime";
        if (n.endsWith(".webm")) return "video/webm";
        if (n.endsWith(".log") || n.endsWith(".txt")) return "text/plain";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".jar")) return "application/java-archive";
        if (n.endsWith(".gz")) return "application/gzip";
        if (n.endsWith(".json")) return "application/json";
        if (n.endsWith(".xml")) return "application/xml";
        return null;
    }

    private String normalizeMime(String mime, String name) {
        if (mime == null) return null;
        String m = mime.toLowerCase(java.util.Locale.ROOT);
        if ("application/octet-stream".equals(m) || "text/x-log".equals(m)
                || "application/x-zip-compressed".equals(m)
                || "application/x-java-archive".equals(m)
                || "application/x-gzip".equals(m)
                || "application/x-json".equals(m)
                || "text/xml".equals(m)) {
            String guessed = guessMime(name);
            return guessed != null ? guessed : null;
        }
        if ("image/jpg".equals(m)) return "image/jpeg";
        if ("image/jpeg".equals(m) || "image/png".equals(m) || "image/webp".equals(m)
                || "video/mp4".equals(m) || "video/quicktime".equals(m)
                || "video/webm".equals(m)
                || "text/plain".equals(m) || "application/pdf".equals(m)
                || "application/zip".equals(m) || "application/java-archive".equals(m)
                || "application/gzip".equals(m) || "application/json".equals(m)
                || "application/xml".equals(m)) {
            return m;
        }
        return null;
    }

    private void clearPickedPhoto() {
        selectedAttachmentUri = null;
        selectedAttachmentName = null;
        selectedAttachmentMime = "image/jpeg";
        viewOnce = false;
        llAttachmentPreview.setVisibility(View.GONE);
        ivAttachmentPreview.setImageDrawable(null);
        ivAttachmentPreview.clearColorFilter();
        ivAttachmentPreview.setPadding(0, 0, 0, 0);
        if (btnViewOnce != null) btnViewOnce.setTextColor(0xFFB7AE9F);
    }

    private void toggleViewOnce() {
        if (selectedAttachmentUri == null) return;
        if (!selectedAttachmentMime.startsWith("image/")
                && !selectedAttachmentMime.startsWith("video/")) {
            Toast.makeText(this, getString(R.string.chat_file_type), Toast.LENGTH_SHORT).show();
            return;
        }
        viewOnce = !viewOnce;
        if (btnViewOnce != null) {
            btnViewOnce.setTextColor(viewOnce ? 0xFFFF8C38 : 0xFFB7AE9F);
        }
    }

    /** small local preview so the picked photo is visible before sending. */
    private void showPickedPhotoPreview(Uri uri) {
        new Thread(() -> {
            Bitmap preview = decodePhoto(uri, 200);
            if (preview == null) return;
            runOnUiThread(() -> ivAttachmentPreview.setImageBitmap(preview));
        }, "KodaSupportPreview").start();
    }

    /**
     * decodes the picked photo at a sane size and applies the exif rotation (ImageDecoder
     * does that for us from android 9 on). returns null when it is no real image.
     */
    private Bitmap decodePhoto(Uri uri, int maxDim) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                android.graphics.ImageDecoder.Source source =
                        android.graphics.ImageDecoder.createSource(getContentResolver(), uri);
                return android.graphics.ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
                    int longest = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                    int sample = 1;
                    while (longest / sample > maxDim) sample *= 2;
                    decoder.setTargetSampleSize(sample);
                    decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                });
            }
            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                android.graphics.BitmapFactory.decodeStream(is, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int longest = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (longest / sample > maxDim) sample *= 2;
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                return android.graphics.BitmapFactory.decodeStream(is, null, opts);
            }
        } catch (Exception | OutOfMemoryError e) {
            AppLogger.log("KodaSupport", "photo decode failed: " + e);
            return null;
        }
    }

    private void updateInputBackground() {
        if (inputPill == null) return;
        inputPill.setBackgroundResource(etMessage != null && etMessage.hasFocus()
                ? R.drawable.bg_chat_input_focus : R.drawable.bg_chat_input_idle);
    }

    /** the field fills from left to right while the real request is running. */
    private void beginSendFill() {
        if (inputPill == null) return;
        sendFillRunning = true;
        inputPill.setBackgroundResource(R.drawable.bg_chat_input_progress);
        final android.graphics.drawable.Drawable bg = inputPill.getBackground();
        bg.setLevel(0);
        sendFillAnim = android.animation.ValueAnimator.ofInt(0, 9000);
        sendFillAnim.setDuration(650);
        sendFillAnim.addUpdateListener(a -> {
            if (inputPill.getBackground() == bg) bg.setLevel((Integer) a.getAnimatedValue());
        });
        sendFillAnim.start();
    }

    private void finishSendFill(boolean ok) {
        if (inputPill == null) return;
        if (sendFillAnim != null) {
            sendFillAnim.cancel();
            sendFillAnim = null;
        }
        final android.graphics.drawable.Drawable bg = inputPill.getBackground();
        if (ok) {
            android.animation.ValueAnimator finish = android.animation.ValueAnimator.ofInt(bg.getLevel(), 10000);
            finish.setDuration(140);
            finish.addUpdateListener(a -> {
                if (inputPill.getBackground() == bg) bg.setLevel((Integer) a.getAnimatedValue());
            });
            finish.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    sendFillRunning = false;
                    updateInputBackground();
                }
            });
            finish.start();
        } else {
            sendFillRunning = false;
            updateInputBackground();
        }
    }

    private void flyOutSendButton() {
        ImageButton send = findViewById(R.id.btn_send);
        if (send == null) return;
        // the plane leaves to the right and comes back in from the left
        send.animate().translationX(dp(58)).scaleX(0.7f).scaleY(0.7f).alpha(0f)
                .setDuration(160)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(() -> {
                    send.setTranslationX(-dp(58));
                    send.setScaleX(1f);
                    send.setScaleY(1f);
                    send.animate().translationX(0f).alpha(1f)
                            .setDuration(200)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator())
                            .start();
                }).start();
    }

    /** the overflow takes over the header; a white line wipes the old row away. */
    private void toggleTopMenu(boolean open) {
        if (llTopBar == null || llTopMenu == null || vMenuLine == null) return;
        if (open == topMenuOpen) return;
        int width = llTopBar.getWidth();
        if (width <= 0) {
            llTopBar.post(() -> toggleTopMenu(open));
            return;
        }
        topMenuOpen = open;
        boolean resolved = "RESOLVED".equalsIgnoreCase(ticketStatus == null ? "" : ticketStatus);
        boolean requested = "CLOSE_REQUESTED".equalsIgnoreCase(ticketStatus == null ? "" : ticketStatus);
        boolean appeal = "UNBAN".equalsIgnoreCase(ticketType == null ? "" : ticketType);
        View close = findViewById(R.id.btn_menu_close);
        if (close != null) close.setVisibility(
                resolved || requested || appeal ? View.GONE : View.VISIBLE);

        llTopBar.setVisibility(View.VISIBLE);
        vMenuLine.setVisibility(View.VISIBLE);
        final android.animation.AnimatorSet set = new android.animation.AnimatorSet();
        if (open) {
            llTopMenu.setVisibility(View.VISIBLE);
            llTopMenu.setTranslationX(width);
            llTopMenu.setAlpha(1f);
            llTopBar.setTranslationX(0f);
            llTopBar.setAlpha(1f);
            vMenuLine.setTranslationX(0f);
            set.playTogether(
                    android.animation.ObjectAnimator.ofFloat(vMenuLine, View.TRANSLATION_X, 0f, width),
                    android.animation.ObjectAnimator.ofFloat(llTopBar, View.TRANSLATION_X, 0f, -width * 0.25f),
                    android.animation.ObjectAnimator.ofFloat(llTopBar, View.ALPHA, 1f, 0f),
                    android.animation.ObjectAnimator.ofFloat(llTopMenu, View.TRANSLATION_X, width, 0f));
        } else {
            llTopBar.setTranslationX(-width * 0.25f);
            llTopBar.setAlpha(0f);
            vMenuLine.setTranslationX(width);
            set.playTogether(
                    android.animation.ObjectAnimator.ofFloat(vMenuLine, View.TRANSLATION_X, width, 0f),
                    android.animation.ObjectAnimator.ofFloat(llTopBar, View.TRANSLATION_X, -width * 0.25f, 0f),
                    android.animation.ObjectAnimator.ofFloat(llTopBar, View.ALPHA, 0f, 1f),
                    android.animation.ObjectAnimator.ofFloat(llTopMenu, View.TRANSLATION_X, 0f, width));
        }
        set.setDuration(open ? 300 : 280);
        set.setInterpolator(new android.view.animation.DecelerateInterpolator());
        set.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                llTopBar.setTranslationX(0f);
                llTopBar.setAlpha(1f);
                vMenuLine.setTranslationX(0f);
                vMenuLine.setVisibility(View.INVISIBLE);
                if (topMenuOpen) {
                    llTopBar.setVisibility(View.INVISIBLE);
                } else {
                    llTopMenu.setVisibility(View.INVISIBLE);
                }
            }
        });
        set.start();
    }

    @Override
    public void onBackPressed() {
        if (attachOverlay != null) {
            closeAttachmentMenu();
            return;
        }
        if (topMenuOpen) {
            toggleTopMenu(false);
            return;
        }
        super.onBackPressed();
    }

    /** the deep black header keeps only the title; the actions live here. */
    private void showTopMenu(View anchor) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(R.drawable.bg_chat_more_panel);
        int pad = dp(6);
        panel.setPadding(pad, pad, pad, pad);

        boolean resolved = "RESOLVED".equalsIgnoreCase(ticketStatus == null ? "" : ticketStatus);
        boolean requested = "CLOSE_REQUESTED".equalsIgnoreCase(ticketStatus == null ? "" : ticketStatus);
        boolean appeal = "UNBAN".equalsIgnoreCase(ticketType == null ? "" : ticketType);

        final android.widget.PopupWindow[] popup = new android.widget.PopupWindow[1];
        if (!resolved && !requested && !appeal) {
            panel.addView(menuRow(R.drawable.ic_close_custom,
                    getString(R.string.chat_request_close), () -> {
                        popup[0].dismiss();
                        requestClose();
                    }));
        }
        panel.addView(menuRow(R.drawable.ic_export_custom,
                getString(R.string.chat_export_title), () -> {
                    popup[0].dismiss();
                    exportChat();
                }));

        int width = dp(216);
        android.widget.PopupWindow window = new android.widget.PopupWindow(panel, width,
                ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup[0] = window;
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.setOutsideTouchable(true);
        window.setElevation(dp(12));
        window.showAsDropDown(anchor, anchor.getWidth() - width, dp(6));
    }

    private View menuRow(int iconRes, String label, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        android.util.TypedValue ripple = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        row.setBackgroundResource(ripple.resourceId);

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(0xFFB7AE9F);
        row.addView(icon, new LinearLayout.LayoutParams(dp(18), dp(18)));

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextColor(0xFFF0F0F0);
        text.setTextSize(13f);
        Typeface koda = androidx.core.content.res.ResourcesCompat.getFont(this, R.font.font_koda);
        if (koda != null) text.setTypeface(koda);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(10);
        row.addView(text, lp);
        row.setOnClickListener(v -> action.run());
        return row;
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private void sendCurrentInput() {
        if (!pending.isEmpty() || !OnlineFeatures.available(this)) return;
        String text = etMessage.getText().toString().trim();
        if (text.isEmpty() && selectedAttachmentUri == null) {
            eu.kodanetwork.mchost.util.ChatSendNudge.play(findViewById(R.id.btn_send));
            return;
        }
        retryUpload = null;
        beginSendFill();
        flyOutSendButton();
        etMessage.setText("");
        if (selectedAttachmentUri != null) {
            Uri uri = selectedAttachmentUri;
            String mime = selectedAttachmentMime;
            String name = selectedAttachmentName;
            boolean once = viewOnce;
            clearPickedPhoto();
            uploadAndSend(text, uri, mime, name, once);
        } else {
            sendText(text, null);
        }
    }

    /** uploads one attachment (image, video, log or pdf) and then posts the message. */
    private void uploadAndSend(String text, Uri uri, String mime, String name, boolean once) {
        final String preview = text.isEmpty()
                ? (name == null || name.isEmpty() ? getString(R.string.chat_attachment) : name)
                : text;
        retryUpload = () -> uploadAndSend(text, uri, mime, name, once);
        addPending(wireText(preview, once), null);
        new Thread(() -> {
            try {
                byte[] data;
                String uploadMime = mime;
                if (mime.startsWith("image/")) {
                    Bitmap bitmap = decodePhoto(uri, MAX_PHOTO_DIM);
                    if (bitmap == null) {
                        failPending(getString(R.string.chat_photo_failed));
                        return;
                    }
                    data = toJpeg(bitmap, PHOTO_QUALITY);
                    bitmap.recycle();
                    uploadMime = "image/jpeg";
                    if (data == null || data.length == 0) {
                        failPending(getString(R.string.chat_photo_failed));
                        return;
                    }
                } else {
                    data = readAttachment(uri, MAX_ATTACHMENT);
                    if (data == null) {
                        failPending(getString(R.string.chat_file_too_large));
                        return;
                    }
                }
                eu.kodanetwork.mchost.util.OnceMedia media = once ? new eu.kodanetwork.mchost.util.OnceMedia(data) : null;
                if (media != null) data = media.payload;
                // the bucket takes no anonymous inserts any more: the device checked
                // function hands out a short lived signed upload URL
                eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient.SupportUploadSlot slot =
                        new eu.kodanetwork.mchost.network.supabase.SupabaseFunctionsClient(SupportChatActivity.this)
                                .requestSupportUploadSlot(uploadMime);
                HttpURLConnection conn = (HttpURLConnection) new URL(slot.uploadUrl).openConnection();
                conn.setRequestMethod("PUT");
                conn.setRequestProperty("Authorization", "Bearer " + PraetorSecurity.getSupabaseKey());
                conn.setRequestProperty("apikey", PraetorSecurity.getSupabaseKey());
                conn.setRequestProperty("Content-Type", uploadMime);
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(data.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(data);
                    os.flush();
                }
                int code = conn.getResponseCode();
                if (code == 200 || code == 201) {
                    lastAttachmentSentAt = System.currentTimeMillis();
                    postMessage(text, slot.publicUrl, media);
                } else {
                    failPending(getString(R.string.chat_upload_failed) + " (" + code + ")");
                }
            } catch (Exception e) {
                AppLogger.log("KodaSupport", "upload failed: " + e.getClass().getSimpleName());
                failPending(getString(R.string.chat_upload_failed));
            }
        }, "KodaSupportUpload").start();
    }

    /** reads a file into memory with a hard cap; null means it was too large. */
    private byte[] readAttachment(Uri uri, long maxBytes) {
        try {
            InputStream opened = "file".equals(uri.getScheme())
                    ? new java.io.FileInputStream(new File(uri.getPath()))
                    : getContentResolver().openInputStream(uri);
            return readStream(opened, maxBytes);
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] readStream(InputStream is, long maxBytes) {
        try (InputStream in = is; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) return null;
            byte[] buffer = new byte[8192];
            int read;
            long total = 0;
            while ((read = is.read(buffer)) > 0) {
                total += read;
                if (total > maxBytes) return null;
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    /** jpeg bytes, with a second, harder pass when the first one is still huge. */
    private byte[] toJpeg(Bitmap bitmap, int quality) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out);
            byte[] data = out.toByteArray();
            if (data.length > 4 * 1024 * 1024) {
                out.reset();
                bitmap.compress(Bitmap.CompressFormat.JPEG, 60, out);
                data = out.toByteArray();
            }
            return data;
        } catch (Exception e) {
            return null;
        }
    }

    private static final String VIEW_ONCE_PREFIX = "[[viewonce]]";

    private String wireText(String text, boolean once) {
        if (!once || text == null) return text;
        return VIEW_ONCE_PREFIX + text;
    }

    /** own message shows up right away, the send runs in the background. */
    private void sendText(String text, String attachmentUrl) {
        if (!pending.isEmpty()) return;
        retryUpload = null;
        addPending(text, attachmentUrl);
        postMessage(text, attachmentUrl, null);
    }

    private void postMessage(String text, String attachmentUrl, eu.kodanetwork.mchost.util.OnceMedia media) {
        new Thread(() -> {
            try {
                JSONObject msgObj = new JSONObject();
                msgObj.put("p_ticket_id", ticketId);
                msgObj.put("p_sender_uuid", myUuid);
                msgObj.put("p_device_token", deviceToken);
                String wire = text == null ? "" : text;
                if (e2eeTicket && !wire.isEmpty()) {
                    wire = eu.kodanetwork.mchost.util.E2EE.encrypt(e2eeKey,wire);
                    if (wire == null) throw new IllegalStateException(getString(R.string.personal_chat_locked));
                }
                if (media != null) {
                    msgObj.put("p_object", Uri.parse(attachmentUrl).getLastPathSegment());
                    msgObj.put("p_secret", media.secret);
                } else if (attachmentUrl != null) {
                    msgObj.put("p_attachment_url",attachmentUrl);
                }
                msgObj.put("p_message",wire);
                SupportApi.makeSupabaseRequest(media != null ? "rest/v1/rpc/rpc_send_once_media"
                        : "rest/v1/rpc/rpc_create_ticket_message","POST",msgObj.toString(),null);
                deliveredPending();
                loadMessages(false);
            } catch (Exception e) {
                failPending(getString(R.string.chat_send_failed));
            }
        }, "KodaSupportSend").start();
    }

    private void addPending(String text, String attachmentUrl) {
        JSONObject local = new JSONObject();
        try {
            local.put("message", text == null ? "" : text);
            local.put("sender_uuid", myUuid);
            local.put("created_at", "");
            local.put("pending", true);
            if (attachmentUrl != null) local.put("local_attachment", attachmentUrl);
        } catch (Exception ignored) {
        }
        runOnUiThread(() -> {
            pending.add(local);
            failedText = null;
            failedAttachmentUrl = null;
            int position = messages.size() + pending.size() - 1;
            adapter.notifyItemInserted(position);
            updateEmptyState();
            // the just sent bubble has to be on screen: it is the target of the flight
            rvChat.scrollToPosition(position);
            rvChat.post(() -> {
                RecyclerView.LayoutManager manager = rvChat.getLayoutManager();
                if (!(manager instanceof LinearLayoutManager)) return;
                View fresh = ((LinearLayoutManager) manager).findViewByPosition(position);
                if (fresh == null) {
                    // the smooth scroll to the bottom is still one frame behind
                    rvChat.post(() -> {
                        View again = ((LinearLayoutManager) manager).findViewByPosition(position);
                        if (again != null) flyPendingBubble(again);
                    });
                    return;
                }
                flyPendingBubble(fresh);
            });
        });
    }

    private void flyPendingBubble(View item) {
        View bubble = item.findViewById(R.id.ll_bubble);
        if (bubble == null) return;
        bubble.post(() -> eu.kodanetwork.mchost.util.ChatFlight.launch(
                findViewById(R.id.support_chat_root),
                findViewById(R.id.btn_send), bubble));
    }

    private void deliveredPending() {
        runOnUiThread(() -> {
            finishSendFill(true);
            int count = pending.size();
            if (count > 0) adapter.notifyItemRangeRemoved(messages.size(), count);
            pending.clear();
            retryUpload=null;
            updateEmptyState();
        });
    }

    private void failPending(String reason) {
        runOnUiThread(() -> {
            finishSendFill(false);
            if (!pending.isEmpty()) {
                JSONObject last = pending.get(pending.size() - 1);
                failedText = last.optString("message", "");
                failedAttachmentUrl = last.optString("local_attachment", null);
            }
            int count = pending.size();
            if (count > 0) adapter.notifyItemRangeRemoved(messages.size(), count);
            pending.clear();
            String text=failedText;
            String attachment=failedAttachmentUrl;
            Runnable upload=retryUpload;
            failedText=failedAttachmentUrl=null;
            retryUpload=null;
            adapter.notifyDataSetChanged();
            updateEmptyState();
            if (isFinishing() || isDestroyed()) return;
            eu.kodanetwork.mchost.util.KodaSheet failure=eu.kodanetwork.mchost.util.KodaSheet.create(this,
                    getString(R.string.chat_send_failed),reason);
            failure.primary(getString(R.string.tool_retry),v -> {
                failure.sheet.dismiss();
                if (upload!=null) upload.run();
                else if (text!=null) sendText(text,attachment);
            });
            failure.secondary(getString(R.string.sd_action_cancel),v -> failure.sheet.dismiss());
            failure.showStyled();
        });
    }

    private void updateEmptyState() {
        if (llChatEmpty == null) return;
        boolean nothingYet = messages.isEmpty() && pending.isEmpty();
        llChatEmpty.setVisibility(nothingYet ? View.VISIBLE : View.GONE);
        if (lottieWait != null) {
            // the hopping blocks run while we are still waiting for the first answer
            lottieWait.setVisibility(firstLoadDone ? View.GONE : View.VISIBLE);
        }
    }

    /** keeps the newest message visible; only moves when the user is at the bottom. */
    private void scrollToBottom(boolean force) {
        if (adapter.getItemCount() == 0) return;
        if (!force && !userAtBottom) return;
        rvChat.post(() -> {
            if (adapter.getItemCount() > 0) {
                rvChat.smoothScrollToPosition(adapter.getItemCount() - 1);
            }
        });
    }

    private void loadMessages(boolean firstCall) {
        if (!OnlineFeatures.available(this)) return;
        new Thread(() -> {
            try {
                JSONObject rpcObj = new JSONObject();
                rpcObj.put("p_ticket_id", ticketId);
                rpcObj.put("p_reporter_uuid", myUuid);
                rpcObj.put("p_device_token", deviceToken);
                String response = SupportApi.makeSupabaseRequest(
                        "rest/v1/rpc/rpc_get_ticket_messages", "POST", rpcObj.toString(), null);
                JSONArray arr = new JSONArray(response);
                List<JSONObject> fresh = new ArrayList<>();
                java.util.Set<String> deleted = eu.kodanetwork.mchost.App.getPrefs(this)
                        .getStringSet(deletedKey(), java.util.Collections.emptySet());
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject msg = arr.getJSONObject(i);
                    if (eu.kodanetwork.mchost.util.E2EE.isEncrypted(msg.optString("message", ""))) {
                        // encrypted means a personal ticket, that flag decides our sending path
                        e2eeTicket = true;
                    }
                    if (deleted.contains(messageKey(msg))) continue;
                    fresh.add(msg);
                }
                runOnUiThread(() -> applyFresh(fresh, firstCall));
            } catch (Exception e) {
                AppLogger.log("KodaSupport", "load failed: " + e.getMessage());
                runOnUiThread(() -> {
                    boolean wasFirst = !firstLoadDone;
                    firstLoadDone = true;
                    connectionProblem = true;
                    if (llConnectionBar != null) llConnectionBar.setVisibility(View.VISIBLE);
                    updateEmptyState();
                    if (wasFirst) adapter.notifyDataSetChanged();
                });
            }
        }, "KodaSupportLoad").start();
    }

    /**
     * appends what is new instead of rebuilding the whole list: the scroll stays calm and
     * the default item animator gives the new bubble its slide in.
     */
    private void applyFresh(List<JSONObject> fresh, boolean firstCall) {
        firstLoadDone = true;
        connectionProblem = false;
        if (llConnectionBar != null) llConnectionBar.setVisibility(View.GONE);

        boolean appended = false;
        if (!firstCall && fresh.size() > messages.size() && samePrefix(fresh, messages.size())) {
            int start = messages.size();
            boolean justSent = false;
            for (int i = start; i < fresh.size(); i++) {
                JSONObject item = fresh.get(i);
                if (myUuid != null && myUuid.equals(item.optString("sender_uuid", ""))
                        && isFreshMessage(item.optString("created_at", ""))) {
                    justSent = true;
                }
                messages.add(item);
            }
            // the sent bubble already flew into place as a pending item; the server
            // copy must not pop in a second time with the list's add animation
            RecyclerView.ItemAnimator animator = rvChat.getItemAnimator();
            if (justSent) rvChat.setItemAnimator(null);
            adapter.notifyItemRangeInserted(start, fresh.size() - start);
            if (justSent) rvChat.post(() -> rvChat.setItemAnimator(animator));
            appended = true;
        } else if (firstCall || fresh.size() != messages.size() || changedAt(fresh)) {
            messages.clear();
            messages.addAll(fresh);
            adapter.notifyDataSetChanged();
        }

        // im offenen Chat gilt alles als gelesen, sonst meldet der Dienst die eigene Antwort
        eu.kodanetwork.mchost.App.getPrefs(this).edit()
                .putLong("ticket_seen_" + ticketId, System.currentTimeMillis()).apply();

        updateEmptyState();
        if (firstCall) {
            scrollToBottom(true);
        } else if (appended) {
            scrollToBottom(false);
        }
    }

    private boolean isFreshMessage(String createdAt) {
        try {
            java.time.OffsetDateTime time = java.time.OffsetDateTime.parse(createdAt);
            return Math.abs(System.currentTimeMillis() - time.toInstant().toEpochMilli()) < 60_000L;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean samePrefix(List<JSONObject> fresh, int count) {
        if (count > fresh.size()) return false;
        for (int i = 0; i < count; i++) {
            if (!messages.get(i).optString("message").equals(fresh.get(i).optString("message"))
                    || !messages.get(i).optString("id").equals(fresh.get(i).optString("id"))) return false;
        }
        return true;
    }

    private boolean changedAt(List<JSONObject> fresh) {
        for (int i = 0; i < fresh.size(); i++) {
            if (!messages.get(i).optString("message").equals(fresh.get(i).optString("message"))
                    || !messages.get(i).optString("id").equals(fresh.get(i).optString("id"))) return true;
        }
        return false;
    }

    private void exportChat() {
        if (messages.isEmpty()) {
            Toast.makeText(this, getString(R.string.chat_export_empty), Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.support_ticket_default_title)).append(": ").append(ticketTitle).append("\n");
        sb.append("Date: ").append(new java.util.Date()).append("\n\n");
        for (JSONObject msg : messages) {
            String senderUuid = msg.optString("sender_uuid", "");
            String shown = messageText(msg);
            String date = msg.optString("created_at", "").split("\\.")[0].replace("T", " ");
            boolean isAdmin = msg.optBoolean("is_admin", false);
            String sender = isAdmin ? getString(R.string.chat_admin)
                    : (senderUuid.equals(myUuid) ? getString(R.string.chat_you) : getString(R.string.chat_system));
            sb.append("[").append(date).append("] ").append(sender).append(":\n");
            if (!shown.isEmpty()) sb.append(shown).append("\n");
            String url = attachmentUrl(msg);
            if (url != null) sb.append(getString(R.string.chat_attachment)).append(": ").append(url).append("\n");
            sb.append("\n");
        }
        Intent sendIntent = new Intent();
        sendIntent.setAction(Intent.ACTION_SEND);
        sendIntent.putExtra(Intent.EXTRA_TEXT, sb.toString());
        sendIntent.setType("text/plain");
        startActivity(Intent.createChooser(sendIntent, getString(R.string.chat_export_title)));
    }

    /** plain text of a message, decrypted for personal tickets and without the url suffix. */
    /** long press: blurred chat behind a small action panel, like the chat apps. */
    private void showMessageActions(JSONObject msg, int position) {
        final String text = messageText(msg);
        final boolean isMe = myUuid != null && myUuid.equals(msg.optString("sender_uuid", ""));
        if (etMessage != null) {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(etMessage.getWindowToken(), 0);
            etMessage.clearFocus();
        }
        View root = findViewById(R.id.support_chat_root);
        root.postDelayed(() -> {
            Bitmap shot = blurSnapshot(root);
            final android.app.Dialog dialog = new android.app.Dialog(this,
                    android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT);
            }
            FrameLayout overlay = new FrameLayout(this);
            if (shot != null) {
                ImageView background = new ImageView(this);
                background.setImageBitmap(shot);
                background.setScaleType(ImageView.ScaleType.CENTER_CROP);
                overlay.addView(background, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            View dim = new View(this);
            dim.setBackgroundColor(0x66000000);
            dim.setOnClickListener(v -> dialog.dismiss());
            overlay.addView(dim, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            LinearLayout panel = new LinearLayout(this);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setBackgroundResource(R.drawable.bg_chat_action_panel);
            panel.setPadding(dp(16), dp(8), dp(16), dp(12));
            panel.setClickable(true);

            View handle = new View(this);
            GradientDrawable handleBg = new GradientDrawable();
            handleBg.setColor(0xFF3A3A44);
            handleBg.setCornerRadius(dp(2));
            handle.setBackground(handleBg);
            LinearLayout.LayoutParams handleParams =
                    new LinearLayout.LayoutParams(dp(32), dp(4));
            handleParams.gravity = Gravity.CENTER_HORIZONTAL;
            handleParams.bottomMargin = dp(10);
            panel.addView(handle, handleParams);

            TextView title = new TextView(this);
            title.setText(getString(R.string.chat_message_actions));
            title.setTextColor(0xFF8A8A8A);
            title.setTextSize(11f);
            title.setPadding(dp(8), 0, dp(8), dp(4));
            panel.addView(title);

            if (!text.isEmpty()) {
                panel.addView(actionRow(getString(R.string.chat_copy), 0xFFF0F0F0, () -> {
                    android.content.ClipboardManager clipboard =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("message", text));
                    }
                    Toast.makeText(this, getString(R.string.chat_copied), Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                }));
            }
            if (isMe && !text.isEmpty() && !msg.optString("id").isEmpty()
                    && !msg.optString("message").startsWith("[[once:")
                    && (!e2eeTicket || e2eeKey != null) && !"CLOSED".equals(ticketStatus)
                    && !"RESOLVED".equals(ticketStatus) && !"CLOSE_REQUESTED".equals(ticketStatus)) {
                panel.addView(actionRow(getString(R.string.chat_edit), 0xFFF0F0F0, () -> {
                    dialog.dismiss();
                    editMessage(msg);
                }));
            }
            panel.addView(actionRow(getString(R.string.chat_delete_for_me), 0xFFFF6B6B, () -> {
                dialog.dismiss();
                deleteLocally(msg);
            }));
            panel.addView(actionRow(getString(R.string.sd_action_cancel), 0xFF8A8A8A,
                    dialog::dismiss));

            overlay.addView(panel, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM));
            dialog.setContentView(overlay);
            dialog.show();
        }, 220);
    }

    private Bitmap blurSnapshot(View root) {
        try {
            int w = root.getWidth();
            int h = root.getHeight();
            if (w <= 0 || h <= 0) return null;
            int sw = Math.max(1, w / 12);
            int sh = Math.max(1, h / 12);
            Bitmap small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(small);
            canvas.scale(sw / (float) w, sh / (float) h);
            root.draw(canvas);
            Bitmap blurred = Bitmap.createScaledBitmap(small, w, h, true);
            small.recycle();
            return blurred;
        } catch (Exception e) {
            return null;
        }
    }

    private View actionRow(String label, int color, Runnable action) {
        TextView row = new TextView(this);
        row.setText(label);
        row.setTextSize(15f);
        row.setTextColor(color);
        row.setPadding(dp(8), dp(13), dp(8), dp(13));
        android.util.TypedValue ripple = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        row.setBackgroundResource(ripple.resourceId);
        row.setOnClickListener(v -> action.run());
        return row;
    }

    private void deleteLocally(JSONObject msg) {
        String key = messageKey(msg);
        java.util.Set<String> deleted = new java.util.HashSet<>(
                eu.kodanetwork.mchost.App.getPrefs(this)
                        .getStringSet(deletedKey(), java.util.Collections.emptySet()));
        deleted.add(key);
        eu.kodanetwork.mchost.App.getPrefs(this).edit()
                .putStringSet(deletedKey(), deleted).apply();
        for (int i = 0; i < messages.size(); i++) {
            if (key.equals(messageKey(messages.get(i)))) {
                messages.remove(i);
                adapter.notifyItemRemoved(i);
                break;
            }
        }
        updateEmptyState();
    }

    private void editMessage(JSONObject msg) {
        String current = messageText(msg);
        eu.kodanetwork.mchost.util.KodaSheet sheet=eu.kodanetwork.mchost.util.KodaSheet.create(
                this,getString(R.string.chat_edit_title));
        EditText editor=sheet.multiLineField(current,getString(R.string.chat_edit_title),4);
        editor.setSelection(current.length());
        sheet.primary(getString(R.string.chat_save),v -> {
                    sheet.sheet.dismiss();
                    String updated = editor.getText().toString().trim();
                    if (updated.isEmpty() || updated.equals(current)) return;
                    new Thread(() -> {
                        try {
                            String before = msg.getString("message");
                            String wire = updated;
                            if (e2eeTicket || eu.kodanetwork.mchost.util.E2EE.isEncrypted(before)) {
                                wire = eu.kodanetwork.mchost.util.E2EE.encrypt(e2eeKey, updated);
                                if (wire == null) throw new IllegalStateException();
                            }
                            JSONObject body = new JSONObject().put("p_ticket_id",ticketId)
                                    .put("p_sender_uuid",myUuid).put("p_device_token",deviceToken)
                                    .put("p_message_id",msg.getString("id")).put("p_previous",before).put("p_message",wire);
                            String response = SupportApi.makeSupabaseRequest("rest/v1/rpc/rpc_edit_ticket_message",
                                    "POST",body.toString(),null);
                            if (!"true".equals(response.trim())) throw new IllegalStateException();
                            eu.kodanetwork.mchost.App.getPrefs(this).edit()
                                    .putString(originalKey(messageKey(msg)),before)
                                    .putString(editKey(messageKey(msg)),wire).apply();
                        } catch (Exception error) {
                            runOnUiThread(() -> Toast.makeText(this,R.string.tool_edit_failed,Toast.LENGTH_LONG).show());
                        }
                        loadMessages(false);
                    }, "EditTicketMessage").start();
        });
        sheet.secondary(getString(R.string.sd_action_cancel),v -> sheet.sheet.dismiss());
        sheet.showStyled();
    }

    private String messageKey(JSONObject msg) {
        String id = msg.optString("id", "");
        if (!id.isEmpty()) return id;
        return Integer.toHexString((msg.optString("sender_uuid", "")
                + "|" + msg.optString("created_at", "")
                + "|" + msg.optString("message", "")).hashCode());
    }

    private String editKey(String key) {
        return "chat_edit_" + ticketId + "_" + key;
    }

    private String originalKey(String key) {
        return "chat_edit_orig_" + ticketId + "_" + key;
    }

    private String deletedKey() {
        return "chat_deleted_" + ticketId;
    }

    private String messageText(JSONObject msg) {
        return serverMessageText(msg);
    }

    private String serverMessageText(JSONObject msg) {
        String raw = msg.optString("message", "");
        if (raw.startsWith("[[once:") && raw.contains("]]")) {
            raw = raw.substring(raw.indexOf("]]")+2);
            if (eu.kodanetwork.mchost.util.E2EE.isEncrypted(raw))
                raw = eu.kodanetwork.mchost.util.E2EE.decrypt(e2eeKey,raw);
            return getString(R.string.chat_view_once) + (raw == null || raw.isEmpty() ? "" : "\n" + raw);
        }
        if (raw.startsWith(VIEW_ONCE_PREFIX)) raw = raw.substring(VIEW_ONCE_PREFIX.length());
        String url = attachmentUrl(msg);
        if (url != null && raw.endsWith(url)) {
            raw = raw.substring(0, raw.length() - url.length());
            if (raw.endsWith("\n")) raw = raw.substring(0, raw.length() - 1);
            if (raw.equals("Attachment:")) raw = "";
            else if (raw.endsWith("\nAttachment:")) raw = raw.substring(0, raw.length() - 12);
        }
        if (eu.kodanetwork.mchost.util.E2EE.isEncrypted(raw)) {
            String plain = eu.kodanetwork.mchost.util.E2EE.decrypt(e2eeKey, raw);
            return plain != null ? plain : getString(R.string.personal_chat_locked);
        }
        return raw;
    }

    /** the photo url of a message: proper column if it ever exists, else the suffix. */
    private String attachmentUrl(JSONObject msg) {
        String local = msg.optString("local_attachment", "");
        if (!local.isEmpty()) return local;
        String column = msg.optString("attachment_url", "");
        if (!column.isEmpty() && !"null".equals(column)) return column;
        String raw = msg.optString("message", "");
        int marker = raw.indexOf("Attachment: http");
        if (marker >= 0) {
            String url = raw.substring(marker + "Attachment: ".length()).trim();
            if (url.startsWith("http")) return url;
        }
        return null;
    }

    /** small in-memory cache, the same photo shows up instantly when scrolling back. */
    private static final java.util.HashMap<String, Bitmap> photoCache = new java.util.HashMap<>();

    /** downloads the photo and decodes it down to maxDim, null when anything goes wrong. */
    private Bitmap decodeFromUrl(String url, int maxDim) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            byte[] data;
            try (InputStream is = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = is.read(buffer)) != -1) out.write(buffer, 0, read);
                data = out.toByteArray();
            }
            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int longest = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (longest / sample > maxDim) sample *= 2;
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = sample;
            return android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Exception | OutOfMemoryError e) {
            AppLogger.log("KodaSupport", "photo download failed: " + e);
            return null;
        }
    }

    /** thumbnail for the bubble; the tag check keeps recycled rows from showing wrong photos. */
    private void loadPhotoThumb(String url, ImageView target) {
        target.setTag(url);
        Bitmap cached = photoCache.get(url);
        if (cached != null) {
            target.setImageBitmap(cached);
            return;
        }
        target.setImageBitmap(null);
        new Thread(() -> {
            Bitmap loaded = decodeFromUrl(url, 480);
            if (loaded == null) return;
            synchronized (photoCache) {
                if (photoCache.size() > 24) photoCache.clear();
                photoCache.put(url, loaded);
            }
            runOnUiThread(() -> {
                if (url.equals(target.getTag())) target.setImageBitmap(loaded);
            });
        }, "KodaSupportThumb").start();
    }

    /** raw bytes of a remote photo, null when anything goes wrong. */
    private byte[] downloadBytes(String url) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            try (InputStream is = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = is.read(buffer)) != -1) out.write(buffer, 0, read);
                return out.toByteArray();
            }
        } catch (Exception e) {
            AppLogger.log("KodaSupport", "photo download failed: " + e);
            return null;
        }
    }

    /** decodes photo bytes down to maxDim, null when it is not a usable image. */
    private Bitmap decodeBytes(byte[] data, int maxDim) {
        try {
            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int longest = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (longest / sample > maxDim) sample *= 2;
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = sample;
            return android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Exception | OutOfMemoryError e) {
            AppLogger.log("KodaSupport", "photo decode failed: " + e);
            return null;
        }
    }

    /** asks the team to close this ticket: the status flips and the marker message goes out. */
    private void requestClose() {
        if ("UNBAN".equalsIgnoreCase(ticketType == null ? "" : ticketType)) return;
        ticketStatus = "CLOSE_REQUESTED";
        refreshSubtitle();
        Toast.makeText(this, getString(R.string.chat_request_close_sent), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("p_ticket_id", ticketId);
                body.put("p_reporter_uuid", myUuid);
                body.put("p_device_token", deviceToken);
                SupportApi.makeSupabaseRequest("rest/v1/rpc/rpc_request_ticket_close",
                        "POST", body.toString(), null);
            } catch (Exception e) {
                AppLogger.log("KodaSupport", "close request failed: " + e.getMessage());
            }
        }, "KodaSupportClose").start();
        sendText("[KODA-CLOSE-REQUEST] " + getString(R.string.chat_request_close), null);
    }

    /**
     * fullscreen photo viewer inside the app: pinch to zoom, double tap to zoom, drag to
     * pan while zoomed, a pull down or up to close while not zoomed, an X in the corner
     * and a download button that drops the photo into the Downloads folder.
     */
    /** videos, archives and logs stay in the app viewer, no browser at all. */
    private void openAttachment(String url, String fileName) {
        String mime = guessMime(url);
        eu.kodanetwork.mchost.ui.AttachmentViewerActivity.open(this, url,
                fileName == null || fileName.isEmpty() ? null : fileName.trim(), mime);
    }

    private void showPhoto(String url) {
        new Thread(() -> {
            byte[] data = downloadBytes(url);
            Bitmap bitmap = data == null ? null : decodeBytes(data, 2048);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (bitmap == null) {
                    Toast.makeText(this, getString(R.string.chat_photo_failed), Toast.LENGTH_SHORT).show();
                    return;
                }
                showPhotoViewer(bitmap, data);
            });
        }, "KodaSupportPhoto").start();
    }

    private void showPhotoViewer(Bitmap bitmap, final byte[] rawData) {
        try {
            final Dialog dialog = eu.kodanetwork.mchost.ui.ActionMotion.track(new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen));
            final android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
            frame.setBackgroundColor(Color.BLACK);
            final eu.kodanetwork.mchost.ui.widget.ZoomablePhotoView photo =
                    new eu.kodanetwork.mchost.ui.widget.ZoomablePhotoView(this);
            photo.setImageBitmap(bitmap);
            frame.addView(photo, new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            int size = (int) (44 * getResources().getDisplayMetrics().density);
            int margin = (int) (12 * getResources().getDisplayMetrics().density);

            ImageButton close = new ImageButton(this);
            close.setImageResource(R.drawable.ic_close_custom);
            close.setBackgroundColor(Color.TRANSPARENT);
            close.setColorFilter(Color.WHITE);
            close.setContentDescription(getString(R.string.chat_photo_close));
            android.widget.FrameLayout.LayoutParams closeParams =
                    new android.widget.FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
            closeParams.topMargin = margin;
            closeParams.rightMargin = margin;
            close.setOnClickListener(v -> dialog.dismiss());
            frame.addView(close, closeParams);

            ImageButton save = new ImageButton(this);
            save.setImageResource(android.R.drawable.stat_sys_download);
            save.setBackgroundColor(Color.TRANSPARENT);
            save.setColorFilter(Color.WHITE);
            save.setContentDescription(getString(R.string.chat_photo_save));
            android.widget.FrameLayout.LayoutParams saveParams =
                    new android.widget.FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.START);
            saveParams.topMargin = margin;
            saveParams.leftMargin = margin;
            save.setOnClickListener(v -> savePhotoToDownloads(rawData));
            frame.addView(save, saveParams);

            photo.setListener(new eu.kodanetwork.mchost.ui.widget.ZoomablePhotoView.Listener() {
                @Override
                public void onPull(float offsetY, float progress) {
                    frame.setAlpha(1f - progress * 0.7f);
                }

                @Override
                public void onPullDismiss() {
                    dialog.dismiss();
                }

                @Override
                public void onPullCancel() {
                    photo.resetView();
                    frame.setAlpha(1f);
                }
            });

            dialog.setContentView(frame);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            }
            dialog.show();
        } catch (Exception e) {
            AppLogger.log("KodaSupport", "photo viewer failed: " + e);
            Toast.makeText(this, getString(R.string.chat_photo_failed), Toast.LENGTH_SHORT).show();
        }
    }

    /** drops the photo into the Downloads folder so it can be kept like a normal file. */
    private void savePhotoToDownloads(byte[] data) {
        try {
            String name = "KodaSupport_" + System.currentTimeMillis() + ".jpg";
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
            if (Build.VERSION.SDK_INT >= 29) {
                values.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_DOWNLOADS);
                android.net.Uri uri = getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new java.io.IOException("downloads uri missing");
                try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                    if (os == null) throw new java.io.IOException("stream missing");
                    os.write(data);
                }
            } else {
                java.io.File dir = android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS);
                java.io.File file = new java.io.File(dir, name);
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(file)) {
                    fos.write(data);
                }
                android.media.MediaScannerConnection.scanFile(this,
                        new String[]{file.getAbsolutePath()}, new String[]{"image/jpeg"}, null);
            }
            Toast.makeText(this, getString(R.string.chat_photo_saved), Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            AppLogger.log("KodaSupport", "photo save failed: " + e);
            Toast.makeText(this, getString(R.string.chat_photo_save_failed), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean isImageUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".gif");
    }

    private class ChatAdapter extends RecyclerView.Adapter<ChatAdapter.ViewHolder> {

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new ViewHolder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_chat_message, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            try {
                bind(holder, position);
            } catch (Exception e) {
                // a single broken message must never take the whole chat down
                AppLogger.log("KodaSupport", "bind failed: " + e);
                holder.tvMessage.setText("");
                holder.tvMessage.setVisibility(View.GONE);
                holder.llAttachment.setVisibility(View.GONE);
                holder.tvState.setVisibility(View.GONE);
            }
        }

        private void bind(ViewHolder holder, int position) {
            boolean isPending = position >= messages.size();
            JSONObject msg = isPending ? pending.get(position - messages.size()) : messages.get(position);

            String text = isPending ? serverMessageText(msg) : messageText(msg);
            String url = isPending ? msg.optString("local_attachment", null) : attachmentUrl(msg);
            boolean imageMsg = url != null && !url.isEmpty() && isImageUrl(url);
            int bubblePad = imageMsg ? 0 : dp(10);
            holder.llBubble.setPadding(bubblePad, bubblePad, bubblePad, imageMsg ? dp(6) : dp(10));
            // a one word message still leaves the timestamp its own line
            holder.llBubble.setMinimumWidth(imageMsg ? 0 : dp(84));
            // the photo becomes part of the bubble: no outline, top corners follow the bubble
            holder.llBubble.setClipToOutline(imageMsg);
            // a recycled row may still carry the flight animation from a pending message
            holder.llBubble.setScaleX(1f);
            holder.llBubble.setScaleY(1f);
            holder.llBubble.setTranslationX(0f);
            holder.llBubble.setTranslationY(0f);
            holder.llBubble.setAlpha(1f);
            holder.llBubble.setLayerType(View.LAYER_TYPE_NONE, null);
            holder.tvMessage.setAlpha(1f);
            holder.llMeta.setAlpha(1f);
            holder.llAttachment.setAlpha(1f);
            holder.tvSenderName.setAlpha(1f);
            holder.tvMessage.setPadding(imageMsg ? dp(10) : 0, imageMsg ? dp(8) : 0,
                    imageMsg ? dp(10) : 0, 0);
            holder.llMeta.setPadding(imageMsg ? dp(10) : 0, 0, imageMsg ? dp(10) : 0,
                    imageMsg ? dp(4) : 0);
            boolean isMe = myUuid != null && myUuid.equals(msg.optString("sender_uuid", ""));
            boolean isAdmin = msg.optBoolean("is_admin", false);
            boolean light = ThemeHelper.isLightMode(SupportChatActivity.this);

            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) holder.llMessageContainer.getLayoutParams();
            params.gravity = isMe ? Gravity.END : Gravity.START;
            holder.llMessageContainer.setLayoutParams(params);
            holder.tvMessage.setMaxWidth((int) (260 * getResources().getDisplayMetrics().density));

            if (isMe) {
                holder.tvSenderName.setVisibility(View.GONE);
                holder.llBubble.setBackgroundResource(light ? R.drawable.bg_chat_bubble_me_light : R.drawable.bg_chat_bubble_me);
                holder.tvMessage.setTextColor(light ? 0xFF111111 : 0xFFFFFFFF);
            } else if (isAdmin) {
                holder.tvSenderName.setVisibility(View.VISIBLE);
                holder.tvSenderName.setText(getString(R.string.chat_admin));
                holder.tvSenderName.setTextColor(0xFFFF8C38);
                holder.llBubble.setBackgroundResource(light ? R.drawable.bg_chat_bubble_admin_light : R.drawable.bg_chat_bubble_admin);
                holder.tvMessage.setTextColor(light ? 0xFF111111 : 0xFFFFFFFF);
            } else {
                holder.tvSenderName.setVisibility(View.VISIBLE);
                holder.tvSenderName.setText(getString(R.string.chat_system));
                holder.tvSenderName.setTextColor(light ? 0xFF555555 : 0xFF9A9AA5);
                holder.llBubble.setBackgroundResource(light ? R.drawable.bg_chat_bubble_system_light : R.drawable.bg_chat_bubble_system);
                holder.tvMessage.setTextColor(light ? 0xFF111111 : 0xFFFFFFFF);
            }
            holder.tvTime.setTextColor(isMe
                    ? (light ? 0xFF5A6B54 : 0xFFB7C9B0)
                    : (light ? 0xFF666666 : 0xFF9A9A9A));
            if (imageMsg) holder.tvSenderName.setVisibility(View.GONE);

            if (text == null || text.isEmpty()) {
                holder.tvMessage.setVisibility(View.GONE);
            } else {
                holder.tvMessage.setVisibility(View.VISIBLE);
                holder.tvMessage.setText(text);
            }
            bindLocalEdit(holder, msg, isPending);

            if (url != null && !url.isEmpty() && isImageUrl(url)) {
                holder.llAttachment.setVisibility(View.VISIBLE);
                holder.ivAttachment.setVisibility(View.VISIBLE);
                holder.tvAttachmentLink.setVisibility(View.GONE);
                loadPhotoThumb(url, holder.ivAttachment);
                holder.ivAttachment.setOnClickListener(v -> showPhoto(url));
            } else if (url != null && !url.isEmpty()) {
                holder.llAttachment.setVisibility(View.VISIBLE);
                holder.ivAttachment.setVisibility(View.GONE);
                holder.tvAttachmentLink.setVisibility(View.VISIBLE);
                holder.tvAttachmentLink.setText(getString(R.string.chat_attachment));
                holder.tvAttachmentLink.setOnClickListener(v -> openAttachment(url, text));
            } else {
                holder.llAttachment.setVisibility(View.GONE);
                holder.ivAttachment.setVisibility(View.GONE);
                holder.tvAttachmentLink.setVisibility(View.GONE);
            }

            String date = msg.optString("created_at", "");
            if (date.contains("T")) {
                String time = date.split("T")[1];
                date = time.substring(0, Math.min(5, time.length()));
            }
            holder.tvTime.setText(date);

            if (isPending) {
                holder.tvState.setVisibility(View.VISIBLE);
                holder.tvState.setText(getString(R.string.chat_sending));
                holder.tvState.setTextColor(0xFF8A8A9A);
                holder.itemView.setOnClickListener(null);
            } else {
                holder.tvState.setVisibility(View.GONE);
                holder.itemView.setOnClickListener(null);
            }

            if (!isPending) {
                holder.itemView.setOnLongClickListener(v -> {
                    int pos = holder.getBindingAdapterPosition();
                    if (pos != RecyclerView.NO_POSITION && pos < messages.size()) {
                        showMessageActions(messages.get(pos), pos);
                    }
                    return true;
                });
            } else {
                holder.itemView.setOnLongClickListener(null);
            }
        }

        private void bindLocalEdit(ViewHolder holder, JSONObject msg, boolean isPending) {
            boolean light = ThemeHelper.isLightMode(SupportChatActivity.this);
            holder.tvEdited.setTextColor(light ? 0xFF777777 : 0xFFB7AE9F);
            holder.tvOriginal.setTextColor(light ? 0xFF333333 : 0xFFD8C4B0);
            String key = messageKey(msg);
            String edited = isPending ? null
                    : eu.kodanetwork.mchost.App.getPrefs(SupportChatActivity.this)
                    .getString(editKey(key), null);
            if (edited == null || !edited.equals(msg.optString("message"))) {
                holder.tvEdited.setVisibility(View.GONE);
                holder.tvOriginal.setVisibility(View.GONE);
                holder.tvEdited.setOnClickListener(null);
                return;
            }
            holder.tvEdited.setVisibility(View.VISIBLE);
            holder.tvEdited.setText(getString(R.string.chat_edited) + " \u25B8");
            holder.tvOriginal.setVisibility(View.GONE);
            holder.tvEdited.setOnClickListener(v -> {
                boolean showing = holder.tvOriginal.getVisibility() == View.VISIBLE;
                if (showing) {
                    holder.tvOriginal.setVisibility(View.GONE);
                    holder.tvEdited.setText(getString(R.string.chat_edited) + " \u25B8");
                } else {
                    String original=eu.kodanetwork.mchost.App.getPrefs(SupportChatActivity.this)
                            .getString(originalKey(key),"");
                    if (eu.kodanetwork.mchost.util.E2EE.isEncrypted(original))
                        original=eu.kodanetwork.mchost.util.E2EE.decrypt(e2eeKey,original);
                    holder.tvOriginal.setText(original);
                    holder.tvOriginal.setVisibility(View.VISIBLE);
                    holder.tvEdited.setText(getString(R.string.chat_edited) + " \u25BE");
                }
            });
        }

        @Override
        public int getItemCount() {
            return messages.size() + pending.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final LinearLayout llMessageContainer, llBubble, llAttachment, llMeta;
            final TextView tvSenderName, tvMessage, tvTime, tvAttachmentLink, tvState;
            final TextView tvEdited, tvOriginal;
            final ImageView ivAttachment;

            ViewHolder(View view) {
                super(view);
                llMessageContainer = view.findViewById(R.id.ll_message_container);
                llBubble = view.findViewById(R.id.ll_bubble);
                llAttachment = view.findViewById(R.id.ll_attachment);
                llMeta = view.findViewById(R.id.ll_meta);
                tvSenderName = view.findViewById(R.id.tv_sender_name);
                tvMessage = view.findViewById(R.id.tv_message);
                tvTime = view.findViewById(R.id.tv_time);
                tvAttachmentLink = view.findViewById(R.id.tv_attachment_link);
                tvState = view.findViewById(R.id.tv_state);
                tvEdited = view.findViewById(R.id.tv_edited);
                tvOriginal = view.findViewById(R.id.tv_original);
                ivAttachment = view.findViewById(R.id.iv_attachment);
            }
        }
    }
}
