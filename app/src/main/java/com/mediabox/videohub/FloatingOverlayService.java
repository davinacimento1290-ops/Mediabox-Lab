package com.mediabox.videohub;

// Build trigger: compile the corrected floating downloader endpoint.

// MEDIABOX music player: floating tab and background audio playback.

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.media.MediaMetadataRetriever;
import android.media.audiofx.Equalizer;
import android.media.audiofx.Visualizer;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.CheckBox;
import android.provider.OpenableColumns;
import android.provider.MediaStore;
import android.os.Environment;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.content.ContentValues;
import android.webkit.CookieManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;
import android.widget.MediaController;
import android.widget.Toast;

import org.json.JSONObject;
import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.UUID;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class FloatingOverlayService extends Service {
    public static final String ACTION_STOP = "com.mediabox.videohub.FLOATING_STOP";
    public static final String ACTION_ADD_TRACKS = "com.mediabox.videohub.ADD_MUSIC_TRACKS";
    public static final String ACTION_TOGGLE_PLAYBACK = "com.mediabox.videohub.TOGGLE_PLAYBACK";
    public static final String ACTION_NEXT_TRACK = "com.mediabox.videohub.NEXT_TRACK";
    public static final String ACTION_PREVIOUS_TRACK = "com.mediabox.videohub.PREVIOUS_TRACK";
    private static final String BASE_URL = "https://mediabox-lab-production.up.railway.app";
    private static final String CHANNEL_ID = "mediabox_floating_downloader";
    private static final int NOTIFICATION_ID = 4103;

    private WindowManager windowManager;
    private TextView bubble;
    private View panel;
    private WindowManager.LayoutParams bubbleParams;
    private EditText linkInput;
    private TextView statusText;
    private TextView titleText;
    private ProgressBar progressBar;
    private Button previewButton;
    private Button downloadButton;
    private VideoView videoPreview;
    private LinearLayout playerContent;
    private LinearLayout playerHome;
    private LinearLayout playerLibraryScreen;
    private LinearLayout playerModuleScreen;
    private LinearLayout playlistContainer;
    private TextView musicStatus;
    private SeekBar musicSeekBar;
    private SeekBar musicVolumeBar;
    private TextView playbackTimeText;
    private boolean userSeeking = false;
    private EditText musicSearchInput;
    private String musicSearchQuery = "";
    private String musicSortMode = "added";
    private Button musicPlayButton;
    private MediaPlayer musicPlayer;
    private MediaSession mediaSession;
    private Equalizer musicEqualizer;
    private TextView lyricsDisplay;
    private ScrollView lyricsScroll;
    private final HashMap<String, String> trackLyrics = new HashMap<>();
    private String currentLyricsUri = null;
    private final ArrayList<String> musicUris = new ArrayList<>();
    private final ArrayList<String> musicTrashUris = new ArrayList<>();
    private final HashMap<String, JSONObject> musicMetadata = new HashMap<>();
    private final HashMap<String, ArrayList<String>> musicPlaylists = new HashMap<>();
    private final LinkedHashSet<String> favoriteMusicUris = new LinkedHashSet<>();
    private final ArrayList<String> playbackQueue = new ArrayList<>();
    private boolean shuffleEnabled = false;
    private int repeatMode = 0; // 0=desligado, 1=fila, 2=faixa
    private int currentMusicIndex = -1;
    private final ArrayList<JSONObject> playbackHistory = new ArrayList<>();
    private long sleepTimerDeadline = 0L;
    private long pendingResumePosition = 0L;
    private boolean resumeAfterPrepare = true;
    private boolean visualizerPermissionGranted = false;
    private Visualizer musicVisualizer;
    private VisualizerBarsView visualizerBarsView;
    private BroadcastReceiver musicFeatureReceiver;
    private BroadcastReceiver audioBecomingNoisyReceiver;

    private boolean panelOpen;
    private volatile boolean downloadRunning;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService mediaImports = Executors.newSingleThreadExecutor();
    private final Runnable playbackProgressTask = new Runnable() {
        @Override public void run() {
            if (musicPlayer == null || musicSeekBar == null || playbackTimeText == null) return;
            try {
                int duration = Math.max(0, musicPlayer.getDuration());
                int position = Math.max(0, musicPlayer.getCurrentPosition());
                musicSeekBar.setMax(Math.max(1, duration));
                if (!userSeeking) musicSeekBar.setProgress(Math.min(position, duration));
                playbackTimeText.setText(formatPlaybackTime(position) + " / " + formatPlaybackTime(duration));
                if (musicPlayer.isPlaying()) handler.postDelayed(this, 500L);
            } catch (Exception ignored) { }
        }
    };
    private final Runnable playbackCheckpoint = new Runnable() {
        @Override public void run() {
            if (musicPlayer != null) {
                persistPlaybackSession();
                handler.postDelayed(this, 5000L);
            }
        }
    };
    private final Runnable pollStatus = new Runnable() {
        @Override public void run() {
            if (!downloadRunning) return;
            network.execute(() -> {
                try {
                    JSONObject state = requestJson("GET", "/status", null);
                    handler.post(() -> updateDownloadState(state));
                } catch (Exception e) {
                    handler.post(() -> setStatus("Reconectando ao servidor..."));
                }
            });
            if (downloadRunning) handler.postDelayed(this, 1200);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        createNotificationChannel();
        initializeMediaSession();
        loadMusicPlaylist();
        registerMusicFeatureReceiver();
        registerAudioBecomingNoisyReceiver();
        restoreSleepTimer();
        startForeground(NOTIFICATION_ID, buildNotification());
        handler.postDelayed(this::restorePlaybackSession, 700L);
        showBubble();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopMusicPlayback();
            getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
                .remove("session_uri").remove("session_position").remove("session_playing")
                .remove("session_queue").apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_ADD_TRACKS.equals(intent.getAction())) {
            ArrayList<String> incoming = intent.getStringArrayListExtra("music_uris");
            if (incoming != null && !incoming.isEmpty()) importMusicFiles(incoming);
        } else if (intent != null && ACTION_TOGGLE_PLAYBACK.equals(intent.getAction())) {
            toggleMusicPlayback();
        } else if (intent != null && ACTION_NEXT_TRACK.equals(intent.getAction())) {
            playNextMusic();
        } else if (intent != null && ACTION_PREVIOUS_TRACK.equals(intent.getAction())) {
            playPreviousMusic();
        }
        return START_STICKY;
    }

    private void initializeMediaSession() {
        if (Build.VERSION.SDK_INT < 21 || mediaSession != null) return;
        mediaSession = new MediaSession(this, "MEDIABOX Player");
        mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
            | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() {
                if (musicPlayer == null) {
                    if (currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()) playMusic(currentMusicIndex);
                    else if (!musicUris.isEmpty()) playMusic(0);
                } else {
                    try { if (!musicPlayer.isPlaying()) toggleMusicPlayback(); } catch (Exception ignored) { }
                }
            }
            @Override public void onPause() {
                try { if (musicPlayer != null && musicPlayer.isPlaying()) toggleMusicPlayback(); }
                catch (Exception ignored) { }
            }
            @Override public void onSkipToNext() { playNextMusic(); }
            @Override public void onSkipToPrevious() { playPreviousMusic(); }
            @Override public void onStop() {
                stopMusicPlayback();
                updateForegroundMusicNotification();
            }
            @Override public void onSeekTo(long position) {
                if (musicPlayer == null) return;
                try {
                    musicPlayer.seekTo((int) Math.max(0L, Math.min(Integer.MAX_VALUE, position)));
                    updatePlaybackProgressNow();
                    persistPlaybackSession();
                    updateForegroundMusicNotification();
                } catch (Exception ignored) { }
            }
        });
        // A sessão fica inativa: o controle de música será feito somente no painel flutuante.
        mediaSession.setActive(false);
    }

    private void updateMediaSessionState() {
        if (mediaSession == null || Build.VERSION.SDK_INT < 21) return;
        try {
            mediaSession.setActive(false);
            mediaSession.setPlaybackState(null);
            mediaSession.setMetadata(null);
        } catch (Exception ignored) { }
    }

    private void applyMediaNotificationStyle(Notification.Builder builder) {
        // Não aplicar MediaStyle: impede o cartão de mídia na central do Redmi.
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "MEDIABOX Downloader Flutuante", NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Mantém a bolinha do MEDIABOX ativa quando o app está fechado.");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent stop = new Intent(this, FloatingOverlayService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
            this, 4104, stop,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("MEDIABOX ativo")
            .setContentText("Painel flutuante em execução.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
                        .addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Desativar", stopPending
            ).build());
        return builder.build();
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable background(int color, int stroke, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(Color.WHITE);
        b.setBackground(background(Color.rgb(22, 48, 78), Color.rgb(53, 115, 157), 12));
        return b;
    }

    private void showBubble() {
        if (bubble != null || !android.provider.Settings.canDrawOverlays(this)) return;
        bubble = new TextView(this);
        bubble.setText("M");
        bubble.setTextColor(Color.rgb(103, 232, 249));
        bubble.setTextSize(21);
        bubble.setGravity(Gravity.CENTER);
        bubble.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        GradientDrawable bg = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{Color.rgb(22, 49, 83), Color.rgb(25, 17, 55)}
        );
        bg.setShape(GradientDrawable.OVAL);
        bg.setStroke(dp(2), Color.rgb(72, 205, 255));
        bubble.setBackground(bg);
        bubble.setElevation(dp(8));

        bubbleParams = new WindowManager.LayoutParams(
            dp(58), dp(58),
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        );
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = dp(14);
        bubbleParams.y = getResources().getDisplayMetrics().heightPixels / 3;
        bubble.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float downX, downY;
            private boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = bubbleParams.x; startY = bubbleParams.y;
                        downX = e.getRawX(); downY = e.getRawY(); moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int)(e.getRawX() - downX), dy = (int)(e.getRawY() - downY);
                        if (Math.abs(dx) > dp(4) || Math.abs(dy) > dp(4)) moved = true;
                        bubbleParams.x = startX + dx; bubbleParams.y = startY + dy;
                        try { windowManager.updateViewLayout(bubble, bubbleParams); } catch (Exception ignored) { }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) openPanel();
                        return true;
                    default: return true;
                }
            }
        });
        try { windowManager.addView(bubble, bubbleParams); }
        catch (Exception e) { bubble = null; stopSelf(); }
    }

    private void openPanel() {
        if (panelOpen || !android.provider.Settings.canDrawOverlays(this)) return;
        panelOpen = true;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(14));
        card.setBackground(background(Color.rgb(7, 13, 25), Color.rgb(56, 189, 248), 20));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = text("MEDIABOX", 17, Color.rgb(103, 232, 249), true);
        header.addView(brand, new LinearLayout.LayoutParams(0, dp(42), 1));

        Button minimize = button("—");
        minimize.setMinWidth(dp(42));
        minimize.setOnClickListener(v -> closePanel());
        header.addView(minimize, new LinearLayout.LayoutParams(dp(46), dp(42)));
        Button close = button("×");
        close.setMinWidth(dp(42));
        close.setOnClickListener(v -> closePanel());
        header.addView(close, new LinearLayout.LayoutParams(dp(46), dp(42)));
        card.addView(header);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(background(Color.rgb(12, 24, 42), Color.rgb(39, 74, 108), 14));
        Button downloadTab = button("⬇  Baixar");
        Button musicTab = button("♫  Reprodutor");
        LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(0, dp(44), 1);
        tabParams.rightMargin = dp(5);
        tabs.addView(downloadTab, tabParams);
        LinearLayout.LayoutParams musicTabParams = new LinearLayout.LayoutParams(0, dp(44), 1);
        musicTabParams.leftMargin = dp(5);
        tabs.addView(musicTab, musicTabParams);
        card.addView(tabs);

        LinearLayout downloaderContent = new LinearLayout(this);
        downloaderContent.setOrientation(LinearLayout.VERTICAL);
        card.addView(downloaderContent);

        TextView subtitle = text("DOWNLOADER FLUTUANTE", 10, Color.rgb(145, 166, 194), true);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, dp(24));
        downloaderContent.addView(subtitle, subParams);

        linkInput = new EditText(this);
        linkInput.setSingleLine(true);
        linkInput.setTextSize(14);
        linkInput.setTextColor(Color.WHITE);
        linkInput.setHintTextColor(Color.rgb(130, 148, 173));
        linkInput.setHint("Cole o link do vídeo aqui");
        linkInput.setPadding(dp(12), 0, dp(12), 0);
        linkInput.setSelectAllOnFocus(false);
        linkInput.setBackground(background(Color.rgb(14, 27, 45), Color.rgb(45, 66, 94), 12));
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, dp(52));
        inputParams.topMargin = dp(8);
        downloaderContent.addView(linkInput, inputParams);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        previewButton = button("Prévia");
        downloadButton = button("Baixar vídeo");
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(0, dp(48), 1);
        actionParams.topMargin = dp(10);
        actionParams.rightMargin = dp(5);
        actions.addView(previewButton, actionParams);
        LinearLayout.LayoutParams downloadParams = new LinearLayout.LayoutParams(0, dp(48), 1);
        downloadParams.topMargin = dp(10);
        downloadParams.leftMargin = dp(5);
        actions.addView(downloadButton, downloadParams);
        downloaderContent.addView(actions);

        titleText = text("Prévia do vídeo aparecerá aqui", 12, Color.rgb(190, 205, 225), true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, dp(34));
        titleParams.topMargin = dp(10);
        downloaderContent.addView(titleText, titleParams);

        videoPreview = new VideoView(this);
        videoPreview.setBackgroundColor(Color.BLACK);
        LinearLayout.LayoutParams videoParams = new LinearLayout.LayoutParams(-1, dp(174));
        videoParams.topMargin = dp(4);
        downloaderContent.addView(videoPreview, videoParams);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(-1, dp(8));
        progressParams.topMargin = dp(12);
        downloaderContent.addView(progressBar, progressParams);

        statusText = text("Cole um link para começar.", 11, Color.rgb(145, 166, 194), false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, dp(42));
        statusParams.topMargin = dp(5);
        downloaderContent.addView(statusText, statusParams);

        previewButton.setOnClickListener(v -> carregarPrevia());
        downloadButton.setOnClickListener(v -> iniciarFluxoDownload());


        playerContent = new LinearLayout(this);
        playerContent.setOrientation(LinearLayout.VERTICAL);
        playerContent.setVisibility(View.GONE);

        // Central de módulos: cada recurso abre sua própria tela dentro do Reprodutor.
        playerHome = new LinearLayout(this);
        playerHome.setOrientation(LinearLayout.VERTICAL);
        TextView playerHeading = text("MEDIABOX PLAYER", 17, Color.rgb(103, 232, 249), true);
        playerHome.addView(playerHeading, new LinearLayout.LayoutParams(-1, dp(34)));
        TextView playerHint = text("Sua central de música. Escolha um módulo para abrir.", 11,
            Color.rgb(160, 180, 205), false);
        playerHome.addView(playerHint, new LinearLayout.LayoutParams(-1, dp(34)));

        addPlayerModuleRow(playerHome,
            new String[]{"♫", "▤", "♥"},
            new String[]{"Biblioteca", "Playlists", "Favoritos"},
            new String[]{"library", "playlists", "favorites"});
        addPlayerModuleRow(playerHome,
            new String[]{"〽", "≋", "▥"},
            new String[]{"Equalizador", "Letras", "Visualizador"},
            new String[]{"equalizer", "lyrics", "visualizer"});
        addPlayerModuleRow(playerHome,
            new String[]{"◷", "◴", "⚙"},
            new String[]{"Histórico", "Temporizador", "Configurações"},
            new String[]{"history", "timer", "settings"});
        playerContent.addView(playerHome);

        // Tela da Biblioteca: mantém os controles de reprodução já existentes.
        playerLibraryScreen = new LinearLayout(this);
        playerLibraryScreen.setOrientation(LinearLayout.VERTICAL);
        playerLibraryScreen.setVisibility(View.GONE);
        Button libraryBack = button("‹  Voltar à central");
        playerLibraryScreen.addView(libraryBack, new LinearLayout.LayoutParams(-1, dp(42)));
        libraryBack.setOnClickListener(v -> showPlayerHome());

        TextView libraryHeading = text("MINHA BIBLIOTECA", 15, Color.rgb(103, 232, 249), true);
        LinearLayout.LayoutParams libraryHeadingParams = new LinearLayout.LayoutParams(-1, dp(32));
        libraryHeadingParams.topMargin = dp(6);
        playerLibraryScreen.addView(libraryHeading, libraryHeadingParams);

        LinearLayout libraryActions = new LinearLayout(this);
        libraryActions.setOrientation(LinearLayout.HORIZONTAL);
        Button addMusicButton = button("+  ADICIONAR");
        Button trashButton = button("▤  LIXEIRA");
        LinearLayout.LayoutParams libraryActionParams = new LinearLayout.LayoutParams(0, dp(44), 1);
        libraryActionParams.setMargins(dp(2), dp(6), dp(3), dp(2));
        libraryActions.addView(addMusicButton, libraryActionParams);
        LinearLayout.LayoutParams trashActionParams = new LinearLayout.LayoutParams(0, dp(44), 1);
        trashActionParams.setMargins(dp(3), dp(6), dp(2), dp(2));
        libraryActions.addView(trashButton, trashActionParams);
        playerLibraryScreen.addView(libraryActions);
        addMusicButton.setOnClickListener(v -> abrirSeletorDeMusicas());
        trashButton.setOnClickListener(v -> showMusicTrash());

        LinearLayout collectionActions = new LinearLayout(this);
        collectionActions.setOrientation(LinearLayout.HORIZONTAL);
        Button playlistsButton = button("♫  PLAYLISTS");
        Button favoritesButton = button("★  FAVORITOS");
        Button queueButton = button("☷  FILA");
        LinearLayout.LayoutParams collectionButtonParams = new LinearLayout.LayoutParams(0, dp(42), 1);
        collectionButtonParams.setMargins(dp(2), dp(3), dp(2), dp(3));
        collectionActions.addView(playlistsButton, collectionButtonParams);
        collectionActions.addView(favoritesButton, new LinearLayout.LayoutParams(0, dp(42), 1));
        collectionActions.addView(queueButton, new LinearLayout.LayoutParams(0, dp(42), 1));
        playerLibraryScreen.addView(collectionActions);
        playlistsButton.setOnClickListener(v -> showPlaylistsDialog());
        favoritesButton.setOnClickListener(v -> playFavorites());
        queueButton.setOnClickListener(v -> showPlaybackQueueDialog());

        LinearLayout musicControls = new LinearLayout(this);
        musicControls.setGravity(Gravity.CENTER);
        musicControls.setOrientation(LinearLayout.HORIZONTAL);
        Button previousMusicButton = button("|◀");
        musicPlayButton = button("▶  Reproduzir");
        Button nextMusicButton = button("▶|");
        LinearLayout.LayoutParams controlSide = new LinearLayout.LayoutParams(0, dp(46), 1);
        controlSide.setMargins(dp(3), dp(8), dp(3), dp(4));
        musicControls.addView(previousMusicButton, controlSide);
        LinearLayout.LayoutParams controlMain = new LinearLayout.LayoutParams(0, dp(46), 1.6f);
        controlMain.setMargins(dp(3), dp(8), dp(3), dp(4));
        musicControls.addView(musicPlayButton, controlMain);
        LinearLayout.LayoutParams controlNext = new LinearLayout.LayoutParams(0, dp(46), 1);
        controlNext.setMargins(dp(3), dp(8), dp(3), dp(4));
        musicControls.addView(nextMusicButton, controlNext);
        playerLibraryScreen.addView(musicControls);
        playbackTimeText = text("0:00 / 0:00", 10, Color.rgb(160, 180, 205), false);
        playerLibraryScreen.addView(playbackTimeText, new LinearLayout.LayoutParams(-1, dp(22)));
        musicSeekBar = new SeekBar(this);
        musicSeekBar.setMax(1);
        playerLibraryScreen.addView(musicSeekBar, new LinearLayout.LayoutParams(-1, dp(30)));
        musicSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) { }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                userSeeking = false;
                if (musicPlayer != null) {
                    try { musicPlayer.seekTo(seekBar.getProgress()); updatePlaybackProgressNow(); }
                    catch (Exception error) { setMusicStatus("Não foi possível avançar nesta faixa."); }
                }
            }
        });
        TextView volumeLabel = text("VOLUME DO REPRODUTOR", 10, Color.rgb(160, 180, 205), true);
        playerLibraryScreen.addView(volumeLabel, new LinearLayout.LayoutParams(-1, dp(20)));
        musicVolumeBar = new SeekBar(this);
        musicVolumeBar.setMax(100);
        int savedVolume = getSharedPreferences("mediabox_music", MODE_PRIVATE).getInt("player_volume", 80);
        musicVolumeBar.setProgress(Math.max(0, Math.min(100, savedVolume)));
        playerLibraryScreen.addView(musicVolumeBar, new LinearLayout.LayoutParams(-1, dp(30)));
        musicVolumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) applyMusicVolume(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        previousMusicButton.setOnClickListener(v -> playPreviousMusic());
        nextMusicButton.setOnClickListener(v -> playNextMusic());
        musicPlayButton.setOnClickListener(v -> toggleMusicPlayback());

        LinearLayout playbackModes = new LinearLayout(this);
        playbackModes.setOrientation(LinearLayout.HORIZONTAL);
        Button shuffleButton = button(shuffleEnabled ? "⇄  ALEATÓRIO: ON" : "⇄  ALEATÓRIO");
        Button repeatButton = button(repeatMode == 0 ? "↻  REPETIR: OFF"
            : repeatMode == 1 ? "↻  REPETIR: FILA" : "↻  REPETIR: FAIXA");
        LinearLayout.LayoutParams modeButtonParams = new LinearLayout.LayoutParams(0, dp(38), 1);
        modeButtonParams.setMargins(dp(2), dp(2), dp(2), dp(4));
        playbackModes.addView(shuffleButton, modeButtonParams);
        playbackModes.addView(repeatButton, new LinearLayout.LayoutParams(0, dp(38), 1));
        playerLibraryScreen.addView(playbackModes);
        shuffleButton.setOnClickListener(v -> {
            shuffleEnabled = !shuffleEnabled;
            if (shuffleEnabled && currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()) {
                String currentUri = musicUris.get(currentMusicIndex);
                if (!playbackQueue.isEmpty() && playbackQueue.contains(currentUri)) {
                    ArrayList<String> remaining = new ArrayList<>(playbackQueue);
                    remaining.remove(currentUri);
                    Collections.shuffle(remaining);
                    playbackQueue.clear();
                    playbackQueue.add(currentUri);
                    playbackQueue.addAll(remaining);
                }
            }
            shuffleButton.setText(shuffleEnabled ? "⇄  ALEATÓRIO: ON" : "⇄  ALEATÓRIO");
            persistMusicCollections();
        });
        repeatButton.setOnClickListener(v -> {
            repeatMode = (repeatMode + 1) % 3;
            repeatButton.setText(repeatMode == 0 ? "↻  REPETIR: OFF"
                : repeatMode == 1 ? "↻  REPETIR: FILA" : "↻  REPETIR: FAIXA");
            persistMusicCollections();
        });

        Button sortButton = button(musicSortLabel());
        playerLibraryScreen.addView(sortButton, new LinearLayout.LayoutParams(-1, dp(38)));
        sortButton.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle("Ordenar biblioteca")
            .setItems(new String[]{"Adição recente", "Título", "Artista", "Álbum"}, (dialog, which) -> {
                musicSortMode = new String[]{"added", "title", "artist", "album"}[which];
                getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
                    .putString("music_sort_mode", musicSortMode).apply();
                sortButton.setText(musicSortLabel());
                renderMusicPlaylist();
            }).show());
        musicSearchInput = new EditText(this);
        musicSearchInput.setSingleLine(true);
        musicSearchInput.setTextSize(12);
        musicSearchInput.setHint("Pesquisar por música, artista ou álbum");
        musicSearchInput.setTextColor(Color.WHITE);
        musicSearchInput.setHintTextColor(Color.rgb(125, 145, 170));
        musicSearchInput.setPadding(dp(12), 0, dp(12), 0);
        musicSearchInput.setBackground(background(Color.rgb(14, 27, 45), Color.rgb(37, 57, 82), 10));
        playerLibraryScreen.addView(musicSearchInput, new LinearLayout.LayoutParams(-1, dp(42)));
        musicSearchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                musicSearchQuery = value == null ? "" : value.toString().trim().toLowerCase(java.util.Locale.ROOT);
                renderMusicPlaylist();
            }
            @Override public void afterTextChanged(Editable value) { }
        });

        musicStatus = text("Nenhuma música selecionada.", 11, Color.rgb(145, 166, 194), false);
        LinearLayout.LayoutParams musicStatusParams = new LinearLayout.LayoutParams(-1, dp(38));
        musicStatusParams.topMargin = dp(4);
        playerLibraryScreen.addView(musicStatus, musicStatusParams);

        playlistContainer = new LinearLayout(this);
        playlistContainer.setOrientation(LinearLayout.VERTICAL);
        playlistContainer.setClipToPadding(false);
        playlistContainer.setPadding(0, 0, 0, dp(8));
        LinearLayout.LayoutParams playlistParams = new LinearLayout.LayoutParams(-1, -2);
        playlistParams.topMargin = dp(4);
        // A lista usa o ScrollView principal do painel flutuante. Evita ScrollViews
        // aninhados, que prendiam o gesto e impediam rolar todas as músicas.
        playerLibraryScreen.addView(playlistContainer, playlistParams);
        playerContent.addView(playerLibraryScreen);

        // Módulos ainda não ligados a uma função real ficam identificados como planejados.
        playerModuleScreen = new LinearLayout(this);
        playerModuleScreen.setOrientation(LinearLayout.VERTICAL);
        playerModuleScreen.setVisibility(View.GONE);
        playerContent.addView(playerModuleScreen);

        card.addView(playerContent);

        downloadTab.setOnClickListener(v -> {
            downloaderContent.setVisibility(View.VISIBLE);
            playerContent.setVisibility(View.GONE);
        });
        musicTab.setOnClickListener(v -> {
            downloaderContent.setVisibility(View.GONE);
            playerContent.setVisibility(View.VISIBLE);
            showPlayerHome();
        });
        renderMusicPlaylist();
        updateMusicControls(null);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(true);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.addView(card, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        panel = scroll;
        int width = Math.min(getResources().getDisplayMetrics().widthPixels - dp(20), dp(430));
        int availableHeight = getResources().getDisplayMetrics().heightPixels - dp(100);
        int height = Math.min(Math.max(dp(300), availableHeight), dp(620));
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            width, height,
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.CENTER;
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        try {
            windowManager.addView(panel, params);
            startPlaybackProgressUpdates();
        } catch (Exception e) { panelOpen = false; panel = null; }
    }

    private void addPlayerModuleRow(LinearLayout parent, String[] icons, String[] labels, String[] modules) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, dp(94));
        rowParams.topMargin = dp(5);
        parent.addView(row, rowParams);
        for (int i = 0; i < labels.length; i++) {
            final String module = modules[i];
            final String label = labels[i];
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(dp(3), dp(5), dp(3), dp(5));
            tile.setBackground(background(Color.rgb(14, 29, 49), Color.rgb(45, 83, 119), 14));
            tile.setClickable(true);
            tile.setFocusable(true);
            LinearLayout.LayoutParams tileParams = new LinearLayout.LayoutParams(0, -1, 1);
            tileParams.setMargins(dp(3), 0, dp(3), 0);
            row.addView(tile, tileParams);
            TextView icon = text(icons[i], 23, Color.rgb(103, 232, 249), true);
            icon.setGravity(Gravity.CENTER);
            tile.addView(icon, new LinearLayout.LayoutParams(-1, dp(38)));
            TextView title = text(label, 10, Color.WHITE, true);
            title.setGravity(Gravity.CENTER);
            tile.addView(title, new LinearLayout.LayoutParams(-1, dp(28)));
            tile.setOnClickListener(v -> openPlayerModule(module, label));
        }
    }

    private void showPlayerHome() {
        releaseMusicVisualizer();
        visualizerBarsView = null;
        if (playerHome != null) playerHome.setVisibility(View.VISIBLE);
        if (playerLibraryScreen != null) playerLibraryScreen.setVisibility(View.GONE);
        if (playerModuleScreen != null) playerModuleScreen.setVisibility(View.GONE);
        renderMusicPlaylist();
    }

    private void openPlayerModule(String module, String label) {
        if ("library".equals(module)) {
            releaseMusicVisualizer();
            visualizerBarsView = null;
            if (playerHome != null) playerHome.setVisibility(View.GONE);
            if (playerModuleScreen != null) playerModuleScreen.setVisibility(View.GONE);
            if (playerLibraryScreen != null) playerLibraryScreen.setVisibility(View.VISIBLE);
            renderMusicPlaylist();
            updateMusicControls(null);
            updatePlaybackProgressNow();
            startPlaybackProgressUpdates();
            return;
        }
        if (playerHome != null) playerHome.setVisibility(View.GONE);
        if (playerLibraryScreen != null) playerLibraryScreen.setVisibility(View.GONE);
        if (playerModuleScreen == null) return;
        if (!"visualizer".equals(module)) {
            releaseMusicVisualizer();
            visualizerBarsView = null;
        }
        playerModuleScreen.removeAllViews();
        if ("equalizer".equals(module)) {
            buildEqualizerModule();
            playerModuleScreen.setVisibility(View.VISIBLE);
            return;
        }
        if ("playlists".equals(module)) {
            buildPlaylistsModule();
            playerModuleScreen.setVisibility(View.VISIBLE);
            return;
        }
        if ("favorites".equals(module)) {
            buildFavoritesModule();
            playerModuleScreen.setVisibility(View.VISIBLE);
            return;
        }
        if ("lyrics".equals(module)) {
            buildLyricsModule();
            playerModuleScreen.setVisibility(View.VISIBLE);
            return;
        }
        if ("visualizer".equals(module)) {
            buildVisualizerModule();
            playerModuleScreen.setVisibility(View.VISIBLE);
            return;
        }
        if ("history".equals(module)) {
            buildHistoryModule();
            playerModuleScreen.setVisibility(View.VISIBLE);
            return;
        }
        if ("timer".equals(module)) {
            buildSleepTimerModule();
            playerModuleScreen.setVisibility(View.VISIBLE);
            return;
        }
        if ("settings".equals(module)) {
            buildPlayerSettingsModule();
            playerModuleScreen.setVisibility(View.VISIBLE);
            return;
        }
        Button back = button("‹  Voltar à central");
        playerModuleScreen.addView(back, new LinearLayout.LayoutParams(-1, dp(42)));
        back.setOnClickListener(v -> showPlayerHome());
        TextView heading = text(label.toUpperCase(), 16, Color.rgb(103, 232, 249), true);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, dp(42));
        headingParams.topMargin = dp(12);
        playerModuleScreen.addView(heading, headingParams);
        TextView status = text("Módulo não reconhecido. Volte à central e selecione uma função disponível.",
            12, Color.rgb(190, 205, 225), false);
        status.setPadding(dp(10), dp(12), dp(10), dp(12));
        status.setBackground(background(Color.rgb(14, 27, 45), Color.rgb(37, 57, 82), 12));
        playerModuleScreen.addView(status, new LinearLayout.LayoutParams(-1, -2));
        playerModuleScreen.setVisibility(View.VISIBLE);
    }

    private void abrirSeletorDeMusicas() {
        try {
            Intent picker = new Intent(this, MusicPickerActivity.class);
            picker.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(picker);
        } catch (Exception e) {
            setMusicStatus("Não foi possível abrir os arquivos: " + e.getMessage());
        }
    }

    private void importMusicFiles(ArrayList<String> incoming) {
        mediaImports.execute(() -> {
            int imported = 0;
            int importedLrc = 0;
            String failure = null;
            ArrayList<String> importedUris = new ArrayList<>();
            HashMap<String, JSONObject> importedMetadata = new HashMap<>();
            HashMap<String, String> importedLyrics = new HashMap<>();
            for (String raw : incoming) {
                if (raw == null || !raw.startsWith("content://")) continue;
                Uri source = Uri.parse(raw);
                File temporary = null;
                try {
                    String originalName = musicDisplayName(raw);
                    if (originalName.toLowerCase(java.util.Locale.ROOT).endsWith(".lrc")) {
                        String lrcText;
                        try (InputStream input = getContentResolver().openInputStream(source);
                             java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
                            if (input == null) throw new java.io.IOException("Não foi possível abrir o arquivo LRC.");
                            byte[] buffer = new byte[8192];
                            int count;
                            int total = 0;
                            while ((count = input.read(buffer)) != -1 && total < 524288) {
                                int accepted = Math.min(count, 524288 - total);
                                output.write(buffer, 0, accepted);
                                total += accepted;
                                if (accepted < count) break;
                            }
                            lrcText = output.toString("UTF-8").trim();
                        }
                        if (lrcText.isEmpty()) throw new java.io.IOException("O arquivo LRC está vazio.");
                        String target = originalName.substring(0, originalName.length() - 4).trim()
                            .toLowerCase(java.util.Locale.ROOT).replace('_', ' ').replace('-', ' ').trim();
                        String matchedUri = null;
                        for (String candidateUri : new ArrayList<>(musicUris)) {
                            File candidate = fileFromMusicUri(candidateUri);
                            if (candidate == null || !candidate.isFile()) continue;
                            String candidateName = candidate.getName();
                            if (candidateName.matches("^[0-9a-fA-F]{8}_.*")) candidateName = candidateName.substring(9);
                            int dot = candidateName.lastIndexOf('.');
                            if (dot > 0) candidateName = candidateName.substring(0, dot);
                            candidateName = candidateName.toLowerCase(java.util.Locale.ROOT)
                                .replace('_', ' ').replace('-', ' ').trim();
                            if (candidateName.equals(target)) { matchedUri = candidateUri; break; }
                        }
                        if (matchedUri == null) throw new java.io.IOException(
                            "Nenhuma música com o mesmo nome foi encontrada. O LRC precisa ter o mesmo nome da faixa.");
                        importedLyrics.put(matchedUri, lrcText);
                        importedLrc++;
                        continue;
                    }
                    String safeName = originalName.replace('/', '_').replace('\\', '_')
                        .replace(':', '_').replace('*', '_').replace('?', '_')
                        .replace('"', '_').replace('<', '_').replace('>', '_')
                        .replace('|', '_').trim();
                    if (safeName.isEmpty() || ".".equals(safeName) || "..".equals(safeName)) {
                        safeName = "audio_" + System.currentTimeMillis();
                    }
                    File library = new File(getFilesDir(), "music-library");
                    if (!library.exists() && !library.mkdirs()) {
                        throw new java.io.IOException("Não foi possível criar a biblioteca privada.");
                    }
                    long expectedSize = -1L;
                    try (Cursor sizeCursor = getContentResolver().query(
                            source, new String[]{OpenableColumns.SIZE}, null, null, null)) {
                        if (sizeCursor != null && sizeCursor.moveToFirst()) {
                            int sizeColumn = sizeCursor.getColumnIndex(OpenableColumns.SIZE);
                            if (sizeColumn >= 0 && !sizeCursor.isNull(sizeColumn)) {
                                expectedSize = sizeCursor.getLong(sizeColumn);
                            }
                        }
                    } catch (Exception ignored) { }
                    if (expectedSize > 0 && library.getUsableSpace() < expectedSize + (5L * 1024L * 1024L)) {
                        throw new java.io.IOException("Espaço insuficiente no armazenamento do celular para importar esta música.");
                    }
                    String unique = UUID.randomUUID().toString().substring(0, 8);
                    File destination = new File(library, unique + "_" + safeName);
                    temporary = new File(library, destination.getName() + ".part");
                    try (InputStream input = getContentResolver().openInputStream(source);
                         FileOutputStream output = new FileOutputStream(temporary)) {
                        if (input == null) throw new java.io.IOException("O Android não conseguiu abrir o arquivo selecionado.");
                        byte[] buffer = new byte[64 * 1024];
                        int count;
                        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                        output.getFD().sync();
                    }
                    if (temporary.length() == 0) throw new java.io.IOException("O arquivo selecionado está vazio.");
                    if (!temporary.renameTo(destination)) {
                        throw new java.io.IOException("Não foi possível finalizar a cópia para a biblioteca.");
                    }
                    temporary = null;
                    String storedUri = Uri.fromFile(destination).toString();
                    JSONObject metadata = readTrackMetadata(destination);
                    if ("no".equalsIgnoreCase(metadata.optString("hasAudio"))) {
                        destination.delete();
                        throw new java.io.IOException("O MP4 selecionado não contém faixa de áudio.");
                    }
                    importedUris.add(storedUri);
                    importedMetadata.put(storedUri, metadata);
                    String embeddedLyrics = extractEmbeddedLyrics(destination);
                    if (!embeddedLyrics.isEmpty()) importedLyrics.put(storedUri, embeddedLyrics);
                    imported++;
                } catch (Exception e) {
                    failure = e.getMessage() == null ? "Falha ao importar um arquivo." : e.getMessage();
                } finally {
                    if (temporary != null && temporary.exists()) temporary.delete();
                }
            }
            final int count = imported;
            final int lrcCount = importedLrc;
            final String error = failure;
            handler.post(() -> {
                for (String importedUri : importedUris) {
                    if (!musicUris.contains(importedUri)) {
                        musicUris.add(importedUri);
                        musicMetadata.put(importedUri, importedMetadata.get(importedUri));
                    }
                    String embeddedLyrics = importedLyrics.get(importedUri);
                    if (embeddedLyrics != null && !embeddedLyrics.trim().isEmpty()
                            && !trackLyrics.containsKey(importedUri)) {
                        trackLyrics.put(importedUri, embeddedLyrics);
                    }
                }
                for (String lyricUri : importedLyrics.keySet()) {
                    String importedText = importedLyrics.get(lyricUri);
                    if (importedText != null && !importedText.trim().isEmpty()) trackLyrics.put(lyricUri, importedText);
                }
                persistMusicPlaylist();
                if (panelOpen) renderMusicPlaylist();
                String message = count > 0
                    ? count + " música(s) copiadas para a biblioteca privada do MEDIABOX."
                    : "Nenhuma música foi importada.";
                if (lrcCount > 0) message += " " + lrcCount + " arquivo(s) LRC associado(s) automaticamente.";
                if (error != null) message += " Erro: " + error;
                updateMusicControls(message);
                if (count > 0 || lrcCount > 0) Toast.makeText(this,
                    count + " música(s) e " + lrcCount + " letra(s) LRC importadas.", Toast.LENGTH_LONG).show();
            });
        });
    }

    private void loadMusicPlaylist() {
        musicUris.clear();
        musicTrashUris.clear();
        musicMetadata.clear();
        SharedPreferences prefs = getSharedPreferences("mediabox_music", MODE_PRIVATE);
        try {
            JSONObject savedLyrics = new JSONObject(prefs.getString("lyrics", "{}"));
            java.util.Iterator<String> lyricKeys = savedLyrics.keys();
            while (lyricKeys.hasNext()) {
                String uri = lyricKeys.next();
                trackLyrics.put(uri, savedLyrics.optString(uri, ""));
            }
        } catch (Exception ignored) { }
        try {
            JSONObject savedPlaylists = new JSONObject(prefs.getString("playlists", "{}"));
            java.util.Iterator<String> playlistNames = savedPlaylists.keys();
            while (playlistNames.hasNext()) {
                String name = playlistNames.next();
                JSONArray tracks = savedPlaylists.optJSONArray(name);
                ArrayList<String> items = new ArrayList<>();
                if (tracks != null) {
                    for (int i = 0; i < tracks.length(); i++) {
                        String uri = tracks.optString(i, "");
                        if (uri.startsWith("file://")) items.add(uri);
                    }
                }
                musicPlaylists.put(name, items);
            }
            JSONArray savedFavorites = new JSONArray(prefs.getString("favorites", "[]"));
            for (int i = 0; i < savedFavorites.length(); i++) {
                String uri = savedFavorites.optString(i, "");
                if (uri.startsWith("file://")) favoriteMusicUris.add(uri);
            }
            shuffleEnabled = prefs.getBoolean("shuffle", false);
            repeatMode = Math.max(0, Math.min(2, prefs.getInt("repeat_mode", 0)));
            musicSortMode = prefs.getString("music_sort_mode", "added");
            if (!"title".equals(musicSortMode) && !"artist".equals(musicSortMode)
                    && !"album".equals(musicSortMode) && !"added".equals(musicSortMode)) musicSortMode = "added";
            JSONArray savedHistory = new JSONArray(prefs.getString("history", "[]"));
            for (int i = 0; i < savedHistory.length(); i++) {
                JSONObject entry = savedHistory.optJSONObject(i);
                if (entry != null && entry.optString("uri", "").startsWith("file://")) playbackHistory.add(entry);
            }
            while (playbackHistory.size() > 100) playbackHistory.remove(0);
        } catch (Exception ignored) { }
        try {
            JSONArray savedTrash = new JSONArray(prefs.getString("trash", "[]"));
            for (int i = 0; i < savedTrash.length(); i++) {
                String uri = savedTrash.optString(i, "");
                if (uri.startsWith("file://")) {
                    File stored = new File(Uri.parse(uri).getPath());
                    if (stored.isFile()) musicTrashUris.add(uri);
                }
            }
        } catch (Exception ignored) { }
        try {
            JSONObject savedMetadata = new JSONObject(prefs.getString("metadata", "{}"));
            java.util.Iterator<String> keys = savedMetadata.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject value = savedMetadata.optJSONObject(key);
                if (value != null) musicMetadata.put(key, value);
            }
        } catch (Exception ignored) { }
        ArrayList<String> legacyUris = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(prefs.getString("playlist", "[]"));
            for (int i = 0; i < saved.length(); i++) {
                String uri = saved.optString(i, "");
                if (uri.startsWith("file://")) {
                    File stored = new File(Uri.parse(uri).getPath());
                    if (stored.isFile()) musicUris.add(uri);
                } else if (uri.startsWith("content://")) {
                    legacyUris.add(uri);
                }
            }
        } catch (Exception ignored) { }
        try {
            JSONArray savedQueue = new JSONArray(prefs.getString("playback_queue", "[]"));
            for (int i = 0; i < savedQueue.length(); i++) {
                String uri = savedQueue.optString(i, "");
                if (musicUris.contains(uri) && !playbackQueue.contains(uri)) playbackQueue.add(uri);
            }
        } catch (Exception ignored) { }
        // Migra referências antigas e procura letras incorporadas em faixas já importadas.
        if (!legacyUris.isEmpty()) importMusicFiles(legacyUris);
        scanExistingTracksForEmbeddedLyrics();
    }

    private void persistMusicPlaylist() {
        JSONArray saved = new JSONArray();
        for (String uri : musicUris) saved.put(uri);
        JSONObject metadata = new JSONObject();
        ArrayList<String> allMetadataUris = new ArrayList<>(musicUris);
        allMetadataUris.addAll(musicTrashUris);
        for (String uri : allMetadataUris) {
            JSONObject item = musicMetadata.get(uri);
            if (item != null) {
                try { metadata.put(uri, item); } catch (Exception ignored) { }
            }
        }
        JSONArray trash = new JSONArray();
        for (String uri : musicTrashUris) trash.put(uri);
        JSONObject playlists = new JSONObject();
        for (String name : musicPlaylists.keySet()) {
            JSONArray tracks = new JSONArray();
            for (String uri : musicPlaylists.get(name)) tracks.put(uri);
            try { playlists.put(name, tracks); } catch (Exception ignored) { }
        }
        JSONArray favorites = new JSONArray();
        for (String uri : favoriteMusicUris) favorites.put(uri);
        JSONObject lyrics = new JSONObject();
        for (String uri : trackLyrics.keySet()) {
            try { lyrics.put(uri, trackLyrics.get(uri)); } catch (Exception ignored) { }
        }
        getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
            .putString("playlist", saved.toString())
            .putString("trash", trash.toString())
            .putString("metadata", metadata.toString())
            .putString("playlists", playlists.toString())
            .putString("favorites", favorites.toString())
            .putString("lyrics", lyrics.toString())
            .putBoolean("shuffle", shuffleEnabled)
            .putInt("repeat_mode", repeatMode)
            .putString("music_sort_mode", musicSortMode)
            .putString("history", new JSONArray(playbackHistory).toString())
            .putString("playback_queue", new JSONArray(playbackQueue).toString()).apply();
    }

    private void persistMusicCollections() {
        persistMusicPlaylist();
    }


    private void scanExistingTracksForEmbeddedLyrics() {
        ArrayList<String> candidates = new ArrayList<>();
        for (String uri : musicUris) {
            if (!trackLyrics.containsKey(uri) || trackLyrics.get(uri) == null
                    || trackLyrics.get(uri).trim().isEmpty()) candidates.add(uri);
        }
        if (candidates.isEmpty()) return;
        mediaImports.execute(() -> {
            HashMap<String, String> found = new HashMap<>();
            for (String uri : candidates) {
                try {
                    File file = new File(Uri.parse(uri).getPath());
                    if (!file.isFile()) continue;
                    String lyrics = extractEmbeddedLyrics(file);
                    if (!lyrics.isEmpty()) found.put(uri, lyrics);
                } catch (Exception ignored) { }
            }
            if (!found.isEmpty()) handler.post(() -> {
                for (String uri : found.keySet()) {
                    if (!trackLyrics.containsKey(uri) || trackLyrics.get(uri) == null
                            || trackLyrics.get(uri).trim().isEmpty()) {
                        trackLyrics.put(uri, found.get(uri));
                    }
                }
                persistMusicPlaylist();
                if (currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()) {
                    String current = musicUris.get(currentMusicIndex);
                    if (found.containsKey(current)) renderLyricsAtCurrentPosition();
                }
                Toast.makeText(this, found.size() + " letra(s) incorporada(s) encontrada(s).",
                    Toast.LENGTH_LONG).show();
            });
        });
    }

    private String extractEmbeddedLyrics(File file) {
        if (file == null || !file.isFile()) return "";
        String name = file.getName().toLowerCase(java.util.Locale.ROOT);
        try {
            if (name.endsWith(".mp3") || name.endsWith(".wav") || name.endsWith(".aiff")
                    || name.endsWith(".aif")) {
                String id3 = extractId3Lyrics(file);
                if (!id3.isEmpty()) return id3;
            }
            if (name.endsWith(".flac")) {
                String flac = extractFlacLyrics(file);
                if (!flac.isEmpty()) return flac;
            }
            if (name.endsWith(".ogg") || name.endsWith(".oga") || name.endsWith(".opus")) {
                String ogg = extractOggLyrics(file);
                if (!ogg.isEmpty()) return ogg;
            }
            if (name.endsWith(".m4a") || name.endsWith(".mp4") || name.endsWith(".m4b")
                    || name.endsWith(".m4p")) {
                String mp4 = extractMp4Lyrics(file);
                if (!mp4.isEmpty()) return mp4;
            }
        } catch (Exception ignored) { }
        return "";
    }


    private String extractFlacLyrics(File file) {
        try (java.io.RandomAccessFile input = new java.io.RandomAccessFile(file, "r")) {
            if (input.length() < 8) return "";
            byte[] signature = new byte[4];
            input.readFully(signature);
            if (signature[0] != 'f' || signature[1] != 'L'
                    || signature[2] != 'a' || signature[3] != 'C') return "";
            boolean last = false;
            while (!last && input.getFilePointer() + 4 <= input.length()) {
                int blockHeader = input.readUnsignedByte();
                last = (blockHeader & 0x80) != 0;
                int blockType = blockHeader & 0x7f;
                int blockLength = (input.readUnsignedByte() << 16)
                    | (input.readUnsignedByte() << 8) | input.readUnsignedByte();
                if (blockLength < 0 || blockLength > 16 * 1024 * 1024
                        || input.getFilePointer() + blockLength > input.length()) return "";
                if (blockType == 4) {
                    byte[] comments = new byte[blockLength];
                    input.readFully(comments);
                    return parseVorbisComments(comments, 0, comments.length);
                }
                input.seek(input.getFilePointer() + blockLength);
            }
        } catch (Exception ignored) { }
        return "";
    }

    private String extractOggLyrics(File file) {
        byte[] vorbis = new byte[]{3, 'v', 'o', 'r', 'b', 'i', 's'};
        byte[] opus = "OpusTags".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        try (java.io.RandomAccessFile input = new java.io.RandomAccessFile(file, "r")) {
            byte[] buffer = new byte[64 * 1024];
            long position = 0;
            int carry = 0;
            while (position < input.length()) {
                int read = (int) Math.min(buffer.length - carry, input.length() - position);
                input.seek(position);
                input.readFully(buffer, carry, read);
                int available = carry + read;
                for (int i = 0; i < available - 8; i++) {
                    int signatureLength = 0;
                    if (matchesBytes(buffer, i, available, vorbis)) signatureLength = vorbis.length;
                    else if (matchesBytes(buffer, i, available, opus)) signatureLength = opus.length;
                    if (signatureLength == 0) continue;
                    long absolute = position - carry + i;
                    long packetStart = absolute + signatureLength;
                    long remaining = Math.min(16L * 1024L * 1024L,
                        input.length() - packetStart);
                    if (remaining < 8) continue;
                    byte[] packet = new byte[(int) remaining];
                    input.seek(packetStart);
                    input.readFully(packet);
                    String lyrics = parseVorbisComments(packet, 0, packet.length);
                    if (!lyrics.isEmpty()) return lyrics;
                }
                position += read;
                carry = Math.min(16, available);
                System.arraycopy(buffer, available - carry, buffer, 0, carry);
            }
        } catch (Exception ignored) { }
        return "";
    }

    private boolean matchesBytes(byte[] source, int offset, int available, byte[] expected) {
        if (offset < 0 || offset + expected.length > available) return false;
        for (int i = 0; i < expected.length; i++) {
            if (source[offset + i] != expected[i]) return false;
        }
        return true;
    }

    private String parseVorbisComments(byte[] data, int offset, int length) {
        try {
            int end = offset + length;
            int cursor = offset;
            if (cursor + 4 > end) return "";
            long vendorLength = readLittleEndianInt(data, cursor);
            cursor += 4;
            if (vendorLength > end - cursor) return "";
            cursor += (int) vendorLength;
            if (cursor + 4 > end) return "";
            long commentCount = readLittleEndianInt(data, cursor);
            cursor += 4;
            if (commentCount > 10000) return "";
            String synced = "";
            for (int i = 0; i < commentCount; i++) {
                if (cursor + 4 > end) break;
                long commentLength = readLittleEndianInt(data, cursor);
                cursor += 4;
                if (commentLength <= 0 || commentLength > end - cursor) break;
                String comment = new String(data, cursor, (int) commentLength,
                    java.nio.charset.StandardCharsets.UTF_8);
                cursor += (int) commentLength;
                int separator = comment.indexOf('=');
                if (separator <= 0) continue;
                String key = comment.substring(0, separator).trim().toUpperCase(java.util.Locale.ROOT);
                if ("LYRICS".equals(key) || "UNSYNCEDLYRICS".equals(key)
                        || "UNSYNCED_LYRICS".equals(key)) return comment.substring(separator + 1).trim();
                if ("SYNCEDLYRICS".equals(key) || "SYNCED_LYRICS".equals(key)) {
                    synced = comment.substring(separator + 1).trim();
                }
            }
            return synced;
        } catch (Exception ignored) { return ""; }
    }

    private long readLittleEndianInt(byte[] data, int offset) {
        return ((long) data[offset] & 0xff)
            | (((long) data[offset + 1] & 0xff) << 8)
            | (((long) data[offset + 2] & 0xff) << 16)
            | (((long) data[offset + 3] & 0xff) << 24);
    }

    private String extractId3Lyrics(File file) {
        try (java.io.RandomAccessFile input = new java.io.RandomAccessFile(file, "r")) {
            if (input.length() < 10) return "";
            byte[] header = new byte[10];
            input.readFully(header);
            if (header[0] != 'I' || header[1] != 'D' || header[2] != '3') return "";
            int major = header[3] & 0xff;
            if (major < 3 || major > 4) return "";
            int tagSize = ((header[6] & 0x7f) << 21) | ((header[7] & 0x7f) << 14)
                | ((header[8] & 0x7f) << 7) | (header[9] & 0x7f);
            if (tagSize <= 0 || tagSize > 16 * 1024 * 1024 || tagSize > input.length() - 10) return "";
            byte[] tag = new byte[tagSize];
            input.readFully(tag);
            int offset = 0;
            while (offset + 10 <= tag.length) {
                String frameId = new String(tag, offset, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
                if (frameId.trim().isEmpty()) break;
                int frameSize;
                if (major == 4) {
                    frameSize = ((tag[offset + 4] & 0x7f) << 21)
                        | ((tag[offset + 5] & 0x7f) << 14)
                        | ((tag[offset + 6] & 0x7f) << 7) | (tag[offset + 7] & 0x7f);
                } else {
                    frameSize = ((tag[offset + 4] & 0xff) << 24)
                        | ((tag[offset + 5] & 0xff) << 16)
                        | ((tag[offset + 6] & 0xff) << 8) | (tag[offset + 7] & 0xff);
                }
                if (frameSize <= 0 || frameSize > tag.length - offset - 10) break;
                int payloadStart = offset + 10;
                if ("USLT".equals(frameId)) {
                    String lyrics = decodeUnsynchronizedLyrics(tag, payloadStart, frameSize);
                    if (!lyrics.isEmpty()) return lyrics;
                } else if ("SYLT".equals(frameId)) {
                    String lyrics = decodeSynchronizedLyrics(tag, payloadStart, frameSize);
                    if (!lyrics.isEmpty()) return lyrics;
                }
                offset = payloadStart + frameSize;
            }
        } catch (Exception ignored) { }
        return "";
    }

    private String decodeUnsynchronizedLyrics(byte[] data, int offset, int length) {
        if (length < 5) return "";
        int encoding = data[offset] & 0xff;
        int textStart = offset + 4;
        int end = offset + length;
        int terminator = findEncodedTerminator(data, textStart, end, encoding);
        if (terminator < 0) return "";
        int lyricsStart = terminator + ((encoding == 1 || encoding == 2) ? 2 : 1);
        return decodeId3Text(data, lyricsStart, end - lyricsStart, encoding).trim();
    }

    private String decodeSynchronizedLyrics(byte[] data, int offset, int length) {
        if (length < 7) return "";
        int encoding = data[offset] & 0xff;
        int timestampFormat = data[offset + 4] & 0xff;
        int cursor = offset + 6;
        int end = offset + length;
        int descriptorEnd = findEncodedTerminator(data, cursor, end, encoding);
        if (descriptorEnd < 0) return "";
        cursor = descriptorEnd + ((encoding == 1 || encoding == 2) ? 2 : 1);
        StringBuilder result = new StringBuilder();
        while (cursor < end) {
            int textEnd = findEncodedTerminator(data, cursor, end, encoding);
            if (textEnd < 0 || textEnd + ((encoding == 1 || encoding == 2) ? 2 : 1) + 4 > end) break;
            String line = decodeId3Text(data, cursor, textEnd - cursor, encoding).trim();
            int terminatorSize = (encoding == 1 || encoding == 2) ? 2 : 1;
            cursor = textEnd + terminatorSize;
            long timestamp = ((long) (data[cursor] & 0xff) << 24)
                | ((long) (data[cursor + 1] & 0xff) << 16)
                | ((long) (data[cursor + 2] & 0xff) << 8) | (data[cursor + 3] & 0xff);
            cursor += 4;
            if (line.isEmpty()) continue;
            long millis = timestampFormat == 2 ? timestamp : (timestamp * 1000L) / 75L;
            long minutes = millis / 60000L;
            long seconds = (millis / 1000L) % 60L;
            long centiseconds = (millis % 1000L) / 10L;
            result.append(String.format(java.util.Locale.US, "[%02d:%02d.%02d] %s\n",
                minutes, seconds, centiseconds, line));
        }
        return result.toString().trim();
    }

    private int findEncodedTerminator(byte[] data, int start, int end, int encoding) {
        int step = (encoding == 1 || encoding == 2) ? 2 : 1;
        for (int i = start; i + step <= end; i += step) {
            if (data[i] == 0 && (step == 1 || data[i + 1] == 0)) return i;
        }
        return -1;
    }

    private String decodeId3Text(byte[] data, int offset, int length, int encoding) {
        if (length <= 0) return "";
        try {
            int charset = encoding == 1 ? 1 : encoding == 2 ? 2
                : encoding == 3 ? 3 : 0;
            java.nio.charset.Charset decoder = charset == 1
                ? java.nio.charset.Charset.forName("UTF-16")
                : charset == 2 ? java.nio.charset.Charset.forName("UTF-16BE")
                : charset == 3 ? java.nio.charset.StandardCharsets.UTF_8
                : java.nio.charset.StandardCharsets.ISO_8859_1;
            return new String(data, offset, length, decoder);
        } catch (Exception ignored) { return ""; }
    }

    private String extractMp4Lyrics(File file) {
        try (java.io.RandomAccessFile input = new java.io.RandomAccessFile(file, "r")) {
            long length = input.length();
            if (length < 16) return "";
            byte[] buffer = new byte[64 * 1024];
            byte[] marker = new byte[]{(byte) 0xa9, 'l', 'y', 'r'};
            long position = 0;
            int carry = 0;
            while (position < length) {
                int read = (int) Math.min(buffer.length - carry, length - position);
                input.seek(position);
                input.readFully(buffer, carry, read);
                int available = carry + read;
                for (int i = 0; i <= available - 12; i++) {
                    if (buffer[i] != marker[0] || buffer[i + 1] != marker[1]
                            || buffer[i + 2] != marker[2] || buffer[i + 3] != marker[3]) continue;
                    int limit = Math.min(available, i + 64 * 1024);
                    for (int j = i + 4; j <= limit - 8; j++) {
                        if (buffer[j + 4] == 'd' && buffer[j + 5] == 'a'
                                && buffer[j + 6] == 't' && buffer[j + 7] == 'a') {
                            int atomSize = ((buffer[j] & 0xff) << 24)
                                | ((buffer[j + 1] & 0xff) << 16)
                                | ((buffer[j + 2] & 0xff) << 8) | (buffer[j + 3] & 0xff);
                            int dataStart = j + 16;
                            int dataLength = atomSize - 16;
                            if (atomSize >= 16 && dataLength > 0 && dataLength <= limit - dataStart) {
                                String lyrics = new String(buffer, dataStart, dataLength,
                                    java.nio.charset.StandardCharsets.UTF_8).trim();
                                if (!lyrics.isEmpty()) return lyrics;
                            }
                        }
                    }
                }
                position += read;
                carry = Math.min(12, available);
                System.arraycopy(buffer, available - carry, buffer, 0, carry);
            }
        } catch (Exception ignored) { }
        return "";
    }

    private JSONObject readTrackMetadata(File file) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        JSONObject result = new JSONObject();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            String hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
            result.put("hasAudio", hasAudio == null ? "unknown" : hasAudio);
            result.put("title", valueOrEmpty(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)));
            result.put("artist", valueOrEmpty(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)));
            result.put("album", valueOrEmpty(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)));
            result.put("duration", valueOrEmpty(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)));
            byte[] embeddedCover = retriever.getEmbeddedPicture();
            if (embeddedCover != null && embeddedCover.length > 0 && embeddedCover.length <= 4 * 1024 * 1024) {
                File coverDirectory = new File(getFilesDir(), "music-library/covers");
                if (coverDirectory.exists() || coverDirectory.mkdirs()) {
                    File coverFile = new File(coverDirectory, UUID.randomUUID().toString() + ".img");
                    try (FileOutputStream coverOutput = new FileOutputStream(coverFile)) {
                        coverOutput.write(embeddedCover);
                        coverOutput.getFD().sync();
                        result.put("coverPath", coverFile.getAbsolutePath());
                    } catch (Exception coverError) {
                        coverFile.delete();
                    }
                }
            }
        } catch (Exception ignored) {
            try { result.put("hasAudio", "unknown"); } catch (Exception ignoredJson) { }
        } finally {
            try { retriever.release(); } catch (Exception ignored) { }
        }
        return result;
    }

    private String valueOrEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private JSONObject metadataFor(String uri) {
        JSONObject item = musicMetadata.get(uri);
        return item == null ? new JSONObject() : item;
    }

    private String trackTitle(String uri) {
        String title = metadataFor(uri).optString("title", "");
        return title.isEmpty() ? musicDisplayName(uri) : title;
    }

    private String formatTrackDuration(String raw) {
        try {
            long totalSeconds = Long.parseLong(raw) / 1000L;
            return String.format(java.util.Locale.getDefault(), "%d:%02d", totalSeconds / 60L, totalSeconds % 60L);
        } catch (Exception ignored) { return ""; }
    }

    private void showEditMusicMetadata(int index) {
        if (index < 0 || index >= musicUris.size()) return;
        String uri = musicUris.get(index);
        JSONObject current = metadataFor(uri);
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), dp(8), dp(20), dp(4));
        EditText title = new EditText(this);
        title.setSingleLine(true);
        title.setHint("Título");
        title.setText(trackTitle(uri));
        EditText artist = new EditText(this);
        artist.setSingleLine(true);
        artist.setHint("Artista");
        artist.setText(current.optString("artist", ""));
        EditText album = new EditText(this);
        album.setSingleLine(true);
        album.setHint("Álbum");
        album.setText(current.optString("album", ""));
        fields.addView(title);
        fields.addView(artist);
        fields.addView(album);
        new AlertDialog.Builder(this)
            .setTitle("Editar informações da música")
            .setView(fields)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar", (dialog, which) -> {
                try {
                    current.put("title", title.getText().toString().trim());
                    current.put("artist", artist.getText().toString().trim());
                    current.put("album", album.getText().toString().trim());
                    musicMetadata.put(uri, current);
                    persistMusicPlaylist();
                    renderMusicPlaylist();
                } catch (Exception ignored) {
                    setMusicStatus("Não foi possível salvar os metadados.");
                }
            }).show();
    }

    private String musicDisplayName(String uriString) {
        Uri uri = Uri.parse(uriString);
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) return cursor.getString(index);
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        String last = uri.getLastPathSegment();
        if (last == null) return "Arquivo de áudio";
        return last.matches("^[0-9a-fA-F]{8}_.*") ? last.substring(9) : last;
    }

    private String musicSortLabel() {
        if ("title".equals(musicSortMode)) return "Ordenar: título A–Z";
        if ("artist".equals(musicSortMode)) return "Ordenar: artista A–Z";
        if ("album".equals(musicSortMode)) return "Ordenar: álbum A–Z";
        return "Ordenar: adição recente";
    }

    private void renderMusicPlaylist() {
        if (playlistContainer == null) return;
        playlistContainer.removeAllViews();
        if (musicUris.isEmpty()) {
            TextView empty = text("Sua lista está vazia. Toque em Adicionar músicas.", 11, Color.rgb(145, 166, 194), false);
            empty.setPadding(dp(8), dp(14), dp(8), dp(14));
            playlistContainer.addView(empty);
            return;
        }
        int visibleTracks = 0;
        ArrayList<Integer> orderedIndices = new ArrayList<>();
        final ArrayList<String> sortKeys = new ArrayList<>(musicUris.size());
        final ArrayList<Long> addedTimes = new ArrayList<>(musicUris.size());
        for (int i = 0; i < musicUris.size(); i++) {
            orderedIndices.add(i);
            String uri = musicUris.get(i);
            JSONObject meta = metadataFor(uri);
            String key = "";
            long addedAt = 0L;
            try {
                if ("title".equals(musicSortMode)) {
                    key = trackTitle(uri);
                } else if ("artist".equals(musicSortMode)) {
                    key = meta.optString("artist", "");
                } else if ("album".equals(musicSortMode)) {
                    key = meta.optString("album", "");
                } else {
                    File stored = fileFromMusicUri(uri);
                    addedAt = stored != null && stored.isFile() ? stored.lastModified() : 0L;
                }
            } catch (RuntimeException ignored) {
                // Metadados danificados ou inacessíveis não podem derrubar o painel.
            }
            sortKeys.add(key == null ? "" : key);
            addedTimes.add(addedAt);
        }
        // O comparador trabalha somente com chaves em memória. Não consulta ContentResolver
        // nem arquivos repetidamente durante o sort (O(n log n)), evitando travamentos.
        Collections.sort(orderedIndices, (left, right) -> {
            if ("title".equals(musicSortMode) || "artist".equals(musicSortMode)
                    || "album".equals(musicSortMode)) {
                int comparison = sortKeys.get(left).compareToIgnoreCase(sortKeys.get(right));
                if (comparison != 0) return comparison;
            } else {
                int comparison = Long.compare(addedTimes.get(right), addedTimes.get(left));
                if (comparison != 0) return comparison;
            }
            return Integer.compare(left, right);
        });
        for (int position = 0; position < orderedIndices.size(); position++) {
            final int index = orderedIndices.get(position);
            String uri = musicUris.get(index);
            JSONObject metadata = metadataFor(uri);
            String searchable = (trackTitle(uri) + " " + metadata.optString("artist", "") + " "
                + metadata.optString("album", "") + " " + musicDisplayName(uri)).toLowerCase(java.util.Locale.ROOT);
            if (!musicSearchQuery.isEmpty() && !searchable.contains(musicSearchQuery)) continue;
            visibleTracks++;
            String artist = metadata.optString("artist", "");
            String duration = formatTrackDuration(metadata.optString("duration", ""));
            String subtitle = artist.isEmpty() ? duration : artist + (duration.isEmpty() ? "" : "  •  " + duration);
            String label = (index == currentMusicIndex ? "♫  " : "♪  ") + trackTitle(uri);
            if (!subtitle.isEmpty()) label += "\n" + subtitle;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(7), dp(4), dp(8), dp(4));
            item.setBackground(background(Color.rgb(14, 27, 45), Color.rgb(37, 57, 82), 10));
            ImageView cover = new ImageView(this);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            LinearLayout.LayoutParams coverParams = new LinearLayout.LayoutParams(dp(44), dp(44));
            coverParams.rightMargin = dp(9);
            String coverPath = metadata.optString("coverPath", "");
            if (!coverPath.isEmpty()) {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = 4;
                android.graphics.Bitmap bitmap = BitmapFactory.decodeFile(coverPath, options);
                if (bitmap != null) cover.setImageBitmap(bitmap);
            }
            if (cover.getDrawable() == null) {
                cover.setImageResource(android.R.drawable.ic_media_play);
                cover.setBackgroundColor(Color.rgb(24, 43, 66));
            }
            item.addView(cover, coverParams);
            TextView itemText = text(label, 12, index == currentMusicIndex ? Color.rgb(103, 232, 249) : Color.WHITE, index == currentMusicIndex);
            itemText.setGravity(Gravity.CENTER_VERTICAL);
            itemText.setMaxLines(2);
            item.addView(itemText, new LinearLayout.LayoutParams(0, -1, 1));
            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(-1, dp(58));
            itemParams.bottomMargin = dp(6);
            playlistContainer.addView(item, itemParams);
            item.setOnClickListener(v -> {
                playbackQueue.clear();
                playbackQueue.addAll(musicUris);
                playMusic(index);
            });
            item.setOnLongClickListener(v -> {
                showTrackOptions(index);
                return true;
            });
        }
        if (visibleTracks == 0) {
            TextView empty = text(musicSearchQuery.isEmpty()
                ? "Sua biblioteca está vazia. Adicione uma música para começar."
                : "Nenhum resultado para essa pesquisa.", 11, Color.rgb(145, 166, 194), false);
            empty.setPadding(dp(8), dp(14), dp(8), dp(14));
            playlistContainer.addView(empty);
        }
    }

    private void showTrackOptions(int index) {
        if (index < 0 || index >= musicUris.size()) return;
        new AlertDialog.Builder(this)
            .setTitle(trackTitle(musicUris.get(index)))
            .setItems(new String[]{"Editar informações", "Selecionar capa pela galeria",
                "Adicionar/remover dos favoritos", "Adicionar a uma playlist", "Mover para a lixeira"}, (dialog, choice) -> {
                String uri = musicUris.get(index);
                if (choice == 0) showEditMusicMetadata(index);
                else if (choice == 1) requestMusicCover(uri);
                else if (choice == 2) toggleFavorite(uri);
                else if (choice == 3) showAddTrackToPlaylist(uri);
                else moveTrackToTrash(index);
            }).show();
    }

    private File fileFromMusicUri(String uri) {
        try { return new File(Uri.parse(uri).getPath()); }
        catch (Exception ignored) { return null; }
    }

    private File uniqueMusicDestination(File directory, String originalName) {
        if (directory == null || originalName == null || originalName.trim().isEmpty()) return null;
        if (!directory.exists() && !directory.mkdirs()) return null;
        if (!directory.isDirectory()) return null;
        File destination = new File(directory, originalName);
        if (!destination.exists()) return destination;
        String extension = "";
        String base = originalName;
        int dot = originalName.lastIndexOf('.');
        if (dot > 0) {
            base = originalName.substring(0, dot);
            extension = originalName.substring(dot);
        }
        return new File(directory, base + "_" + UUID.randomUUID().toString() + extension);
    }

    private boolean moveFileSafely(File source, File destination) {
        if (source == null || destination == null || !source.isFile() || !source.canRead()) return false;
        File parent = destination.getParentFile();
        if (parent == null || (!parent.exists() && !parent.mkdirs()) || !parent.isDirectory()) return false;
        if (destination.exists()) return false;
        return source.renameTo(destination);
    }

    private void moveTrackToTrash(int index) {
        if (index < 0 || index >= musicUris.size()) return;
        try {
            String oldUri = musicUris.get(index);
            File source = fileFromMusicUri(oldUri);
            File trashDirectory = new File(getFilesDir(), "music-trash");
            File destination = source == null ? null : uniqueMusicDestination(trashDirectory, source.getName());
            if (!moveFileSafely(source, destination)) {
                setMusicStatus("Não foi possível mover a música para a lixeira. O arquivo foi mantido na biblioteca.");
                return;
            }
            boolean removedCurrentTrack = currentMusicIndex == index;
            if (removedCurrentTrack) {
                stopMusicPlayerOnly();
                getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
                    .remove("session_uri").remove("session_position").remove("session_playing")
                    .remove("session_queue").apply();
            }
            String newUri = Uri.fromFile(destination).toString();
            musicUris.remove(index);
            musicTrashUris.add(newUri);
            // Mantém o histórico ligado ao arquivo mesmo enquanto ele está na lixeira.
            for (JSONObject historyEntry : playbackHistory) {
                if (oldUri.equals(historyEntry.optString("uri", ""))) {
                    try { historyEntry.put("uri", newUri); } catch (Exception ignored) { }
                }
            }
            favoriteMusicUris.remove(oldUri);
            for (ArrayList<String> tracks : musicPlaylists.values()) tracks.remove(oldUri);
            playbackQueue.remove(oldUri);
            String savedLyrics = trackLyrics.remove(oldUri);
            if (savedLyrics != null) trackLyrics.put(newUri, savedLyrics);
            JSONObject metadata = musicMetadata.remove(oldUri);
            if (metadata != null) musicMetadata.put(newUri, metadata);
            if (currentMusicIndex > index) currentMusicIndex--;
            else if (currentMusicIndex == index) currentMusicIndex = -1;
            persistMusicPlaylist();
            renderMusicPlaylist();
            updateMusicControls("Música movida para a lixeira. Você pode restaurá-la depois.");
            updateForegroundMusicNotification();
        } catch (RuntimeException error) {
            setMusicStatus("A lixeira não conseguiu mover essa música. A biblioteca foi preservada.");
        }
    }

    private void showMusicTrash() {
        try {
            ArrayList<String> snapshot = new ArrayList<>(musicTrashUris);
            if (snapshot.isEmpty()) {
                new AlertDialog.Builder(this).setTitle("Lixeira").setMessage("A lixeira está vazia.")
                    .setPositiveButton("Fechar", null).show();
                return;
            }
            String[] labels = new String[snapshot.size()];
            for (int i = 0; i < snapshot.size(); i++) {
                String uri = snapshot.get(i);
                String title = metadataFor(uri).optString("title", "");
                if (title == null || title.trim().isEmpty()) title = musicDisplayName(uri);
                labels[i] = title + "  •  Restaurar ou excluir";
            }
            new AlertDialog.Builder(this).setTitle("Lixeira do MEDIABOX")
                .setItems(labels, (dialog, index) -> {
                    if (index >= 0 && index < snapshot.size()) showTrashItemActions(snapshot.get(index));
                }).setNegativeButton("Fechar", null).show();
        } catch (RuntimeException error) {
            setMusicStatus("Não foi possível abrir a lixeira. Tente novamente.");
        }
    }

    private void showTrashItemActions(String uri) {
        if (uri == null || !musicTrashUris.contains(uri)) return;
        try {
            new AlertDialog.Builder(this)
                .setTitle("Item da lixeira")
                .setItems(new String[]{"Restaurar para a biblioteca", "Excluir permanentemente"}, (dialog, choice) -> {
                    if (!musicTrashUris.contains(uri)) return;
                    if (choice == 0) restoreTrashItem(uri);
                    else confirmPermanentDelete(uri);
                }).show();
        } catch (RuntimeException error) {
            setMusicStatus("Não foi possível abrir as ações deste item.");
        }
    }

    private String restoreTrashItem(String uri) {
        int index = musicTrashUris.indexOf(uri);
        if (index < 0) return null;
        try {
            File source = fileFromMusicUri(uri);
            File library = new File(getFilesDir(), "music-library");
            File destination = source == null ? null : uniqueMusicDestination(library, source.getName());
            if (!moveFileSafely(source, destination)) {
                setMusicStatus("Não foi possível restaurar o arquivo. Ele continua na lixeira.");
                return null;
            }
            String newUri = Uri.fromFile(destination).toString();
            musicTrashUris.remove(uri);
            musicUris.add(newUri);
            for (ArrayList<String> tracks : musicPlaylists.values()) {
                for (int i = 0; i < tracks.size(); i++) if (uri.equals(tracks.get(i))) tracks.set(i, newUri);
            }
            if (favoriteMusicUris.remove(uri)) favoriteMusicUris.add(newUri);
            String savedLyrics = trackLyrics.remove(uri);
            if (savedLyrics != null) trackLyrics.put(newUri, savedLyrics);
            JSONObject metadata = musicMetadata.remove(uri);
            if (metadata != null) musicMetadata.put(newUri, metadata);
            for (JSONObject historyEntry : playbackHistory) {
                if (uri.equals(historyEntry.optString("uri", ""))) {
                    try { historyEntry.put("uri", newUri); } catch (Exception ignored) { }
                }
            }
            persistMusicPlaylist();
            renderMusicPlaylist();
            setMusicStatus("Música restaurada para a biblioteca.");
            return newUri;
        } catch (RuntimeException error) {
            setMusicStatus("Não foi possível restaurar esse item. Ele continua na lixeira.");
            return null;
        }
    }

    private void confirmPermanentDelete(String uri) {
        if (uri == null || !musicTrashUris.contains(uri)) return;
        try {
            new AlertDialog.Builder(this)
                .setTitle("Excluir permanentemente?")
                .setMessage("O arquivo será apagado do armazenamento privado do MEDIABOX e não poderá ser restaurado.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Excluir", (dialog, which) -> deleteTrashItem(uri)).show();
        } catch (RuntimeException error) {
            setMusicStatus("Não foi possível confirmar a exclusão.");
        }
    }

    private void deleteTrashItem(String uri) {
        if (uri == null || !musicTrashUris.contains(uri)) return;
        try {
            File file = fileFromMusicUri(uri);
            if (file == null || !file.isFile() || !file.delete()) {
                setMusicStatus("Não foi possível excluir o arquivo. Ele permanece na lixeira.");
                return;
            }
            JSONObject metadata = musicMetadata.remove(uri);
            if (metadata != null) {
                String coverPath = metadata.optString("coverPath", "");
                if (!coverPath.isEmpty()) {
                    File cover = new File(coverPath);
                    if (cover.isFile()) cover.delete();
                }
            }
            musicTrashUris.remove(uri);
            favoriteMusicUris.remove(uri);
            trackLyrics.remove(uri);
            for (ArrayList<String> tracks : musicPlaylists.values()) tracks.remove(uri);
            persistMusicPlaylist();
            setMusicStatus("Arquivo excluído permanentemente.");
        } catch (RuntimeException error) {
            setMusicStatus("Ocorreu um erro ao excluir. O item foi mantido na lixeira sempre que possível.");
        }
    }

    private void showPlaylistsDialog() {
        ArrayList<String> names = new ArrayList<>(musicPlaylists.keySet());
        ArrayList<String> options = new ArrayList<>(names);
        options.add("＋ Criar playlist");
        if (options.size() == 1) {
            new AlertDialog.Builder(this).setTitle("Playlists")
                .setItems(options.toArray(new String[0]), (dialog, which) -> createMusicPlaylist()).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Suas playlists")
            .setItems(options.toArray(new String[0]), (dialog, which) -> {
                if (which == names.size()) createMusicPlaylist();
                else showPlaylistActions(names.get(which));
            }).setNegativeButton("Fechar", null).show();
    }

    private void createMusicPlaylist() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Nome da playlist");
        new AlertDialog.Builder(this).setTitle("Criar playlist").setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Criar", (dialog, which) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty() || musicPlaylists.containsKey(name)) {
                    setMusicStatus("Nome vazio ou já utilizado.");
                    return;
                }
                musicPlaylists.put(name, new ArrayList<>());
                persistMusicCollections();
                setMusicStatus("Playlist criada: " + name);
                if (playerModuleScreen != null && playerModuleScreen.getVisibility() == View.VISIBLE) {
                    buildPlaylistsModule();
                } else showPlaylistsDialog();
            }).show();
    }

    private void showPlaylistActions(String name) {
        new AlertDialog.Builder(this).setTitle(name)
            .setItems(new String[]{"Abrir/reproduzir", "Adicionar músicas da biblioteca",
                "Renomear", "Excluir playlist"}, (dialog, which) -> {
                if (which == 0) playMusicPlaylist(name);
                else if (which == 1) showPlaylistTrackPicker(name);
                else if (which == 2) renameMusicPlaylist(name);
                else confirmDeleteMusicPlaylist(name);
            }).show();
    }

    private void playMusicPlaylist(String name) {
        ArrayList<String> tracks = musicPlaylists.get(name);
        if (tracks == null) return;
        playbackQueue.clear();
        for (String uri : tracks) if (musicUris.contains(uri)) playbackQueue.add(uri);
        if (shuffleEnabled) Collections.shuffle(playbackQueue);
        if (playbackQueue.isEmpty()) {
            setMusicStatus("Esta playlist ainda não tem músicas disponíveis.");
            return;
        }
        int index = musicUris.indexOf(playbackQueue.get(0));
        setMusicStatus("Playlist: " + name);
        playMusic(index);
    }

    private void showPlaylistTrackPicker(String name) {
        ArrayList<Integer> indices = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        for (int i = 0; i < musicUris.size(); i++) {
            indices.add(i);
            labels.add(trackTitle(musicUris.get(i)) + (musicPlaylists.get(name).contains(musicUris.get(i)) ? "  ✓" : ""));
        }
        if (labels.isEmpty()) {
            setMusicStatus("Adicione músicas à biblioteca primeiro.");
            return;
        }
        boolean[] selected = new boolean[indices.size()];
        ArrayList<Integer> chosen = new ArrayList<>();
        for (int i = 0; i < indices.size(); i++) {
            if (musicPlaylists.get(name).contains(musicUris.get(i))) {
                selected[i] = true;
                chosen.add(i);
            }
        }
        new AlertDialog.Builder(this).setTitle("Músicas de " + name)
            .setMultiChoiceItems(labels.toArray(new String[0]), selected, (dialog, which, checked) -> {
                if (checked && !chosen.contains(which)) chosen.add(which);
                else if (!checked) chosen.remove(Integer.valueOf(which));
            }).setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar", (dialog, which) -> {
                ArrayList<String> tracks = musicPlaylists.get(name);
                tracks.clear();
                for (int selectedIndex : chosen) tracks.add(musicUris.get(indices.get(selectedIndex)));
                persistMusicCollections();
                setMusicStatus("Playlist atualizada: " + name);
            }).show();
    }

    private void showAddTrackToPlaylist(String uri) {
        if (musicPlaylists.isEmpty()) {
            createMusicPlaylist();
            return;
        }
        ArrayList<String> names = new ArrayList<>(musicPlaylists.keySet());
        new AlertDialog.Builder(this).setTitle("Adicionar a uma playlist")
            .setItems(names.toArray(new String[0]), (dialog, which) -> {
                ArrayList<String> tracks = musicPlaylists.get(names.get(which));
                if (!tracks.contains(uri)) tracks.add(uri);
                persistMusicCollections();
                setMusicStatus("Adicionada a " + names.get(which));
            }).show();
    }

    private void renameMusicPlaylist(String oldName) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(oldName);
        new AlertDialog.Builder(this).setTitle("Renomear playlist").setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar", (dialog, which) -> {
                String newName = input.getText().toString().trim();
                if (newName.isEmpty() || (!newName.equals(oldName) && musicPlaylists.containsKey(newName))) {
                    setMusicStatus("Nome vazio ou já utilizado.");
                    return;
                }
                ArrayList<String> tracks = musicPlaylists.remove(oldName);
                musicPlaylists.put(newName, tracks);
                persistMusicCollections();
                showPlaylistsDialog();
            }).show();
    }

    private void confirmDeleteMusicPlaylist(String name) {
        new AlertDialog.Builder(this).setTitle("Excluir playlist?")
            .setMessage("As músicas originais continuarão na biblioteca.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Excluir", (dialog, which) -> {
                musicPlaylists.remove(name);
                persistMusicCollections();
                setMusicStatus("Playlist excluída.");
            }).show();
    }

    private void toggleFavorite(String uri) {
        if (favoriteMusicUris.contains(uri)) {
            favoriteMusicUris.remove(uri);
            setMusicStatus("Removida dos favoritos.");
        } else {
            favoriteMusicUris.add(uri);
            setMusicStatus("Adicionada aos favoritos.");
        }
        persistMusicCollections();
        renderMusicPlaylist();
    }

    private void playFavorites() {
        playbackQueue.clear();
        for (String uri : favoriteMusicUris) if (musicUris.contains(uri)) playbackQueue.add(uri);
        if (shuffleEnabled) Collections.shuffle(playbackQueue);
        if (playbackQueue.isEmpty()) {
            setMusicStatus("Você ainda não adicionou favoritos.");
            return;
        }
        playMusic(musicUris.indexOf(playbackQueue.get(0)));
    }

    private void applyMusicVolume(int percent) {
        int safePercent = Math.max(0, Math.min(100, percent));
        getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
            .putInt("player_volume", safePercent).apply();
        if (musicPlayer != null) {
            try {
                float volume = safePercent / 100f;
                musicPlayer.setVolume(volume, volume);
            } catch (Exception error) {
                setMusicStatus("Não foi possível alterar o volume desta faixa.");
            }
        }
    }

    private void applyPlaybackSpeed(float requestedSpeed) {
        float safeSpeed = Math.max(0.5f, Math.min(2.0f, requestedSpeed));
        getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
            .putFloat("playback_speed", safeSpeed).apply();
        if (musicPlayer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                musicPlayer.setPlaybackParams(musicPlayer.getPlaybackParams().setSpeed(safeSpeed));
            } catch (Exception error) {
                setMusicStatus("A velocidade não pôde ser alterada neste momento.");
            }
        }
    }

    private void attachMusicEqualizer(int audioSessionId) {
        if (musicEqualizer != null) {
            try { musicEqualizer.release(); } catch (Exception ignored) { }
            musicEqualizer = null;
        }
        try {
            musicEqualizer = new Equalizer(0, audioSessionId);
            musicEqualizer.setEnabled(true);
            SharedPreferences prefs = getSharedPreferences("mediabox_music", MODE_PRIVATE);
            String saved = prefs.getString("equalizer_levels", "{}");
            JSONObject levels = new JSONObject(saved);
            short[] range = musicEqualizer.getBandLevelRange();
            short count = musicEqualizer.getNumberOfBands();
            for (short band = 0; band < count; band++) {
                String key = String.valueOf(band);
                if (levels.has(key)) {
                    int requested = levels.optInt(key, 0);
                    short safeLevel = (short) Math.max(range[0], Math.min(range[1], requested));
                    musicEqualizer.setBandLevel(band, safeLevel);
                }
            }
            // Se o usuário escolheu um perfil sem uma sessão de áudio ativa,
            // aplica o perfil automaticamente quando a próxima faixa iniciar.
            if (levels.length() == 0) {
                String preset = prefs.getString("equalizer_preset", "Flat");
                if (!"Flat".equals(preset)) applyEqualizerPreset(preset);
            }
        } catch (Exception e) {
            if (musicEqualizer != null) {
                try { musicEqualizer.release(); } catch (Exception ignored) { }
                musicEqualizer = null;
            }
        }
    }

    private void saveEqualizerBand(short band, short level) {
        if (musicEqualizer == null) return;
        try {
            musicEqualizer.setBandLevel(band, level);
            SharedPreferences prefs = getSharedPreferences("mediabox_music", MODE_PRIVATE);
            JSONObject levels = new JSONObject(prefs.getString("equalizer_levels", "{}"));
            levels.put(String.valueOf(band), level);
            prefs.edit().putString("equalizer_levels", levels.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void applyEqualizerPreset(String preset) {
        if (preset == null || !("Flat".equals(preset) || "Graves".equals(preset)
                || "Vocal".equals(preset) || "Agudos".equals(preset) || "Clássico".equals(preset))) {
            setMusicStatus("Perfil de equalização inválido.");
            return;
        }
        SharedPreferences prefs = getSharedPreferences("mediabox_music", MODE_PRIVATE);
        if (musicEqualizer == null) {
            prefs.edit().putString("equalizer_preset", preset)
                .putString("equalizer_levels", "{}").apply();
            setMusicStatus("Perfil " + preset + " salvo. Será aplicado quando uma música iniciar.");
            return;
        }
        try {
            short[] range = musicEqualizer.getBandLevelRange();
            short bandCount = musicEqualizer.getNumberOfBands();
            if (range == null || range.length < 2 || bandCount <= 0 || range[1] < range[0]) {
                throw new IllegalStateException("Equalizador incompatível com este dispositivo.");
            }
            JSONObject saved = new JSONObject();
            for (short band = 0; band < bandCount; band++) {
                int hz = Math.max(0, musicEqualizer.getCenterFreq(band) / 1000);
                float db = 0f;
                if ("Graves".equals(preset)) {
                    db = hz <= 250 ? 5f : hz <= 1000 ? 2.5f : hz >= 8000 ? 1f : 0f;
                } else if ("Vocal".equals(preset)) {
                    db = hz < 180 ? -2f : hz <= 1000 ? 1.5f : hz <= 4000 ? 3f : 0f;
                } else if ("Agudos".equals(preset)) {
                    db = hz < 250 ? -1.5f : hz >= 4000 ? 4f : hz >= 2000 ? 2f : 0f;
                } else if ("Clássico".equals(preset)) {
                    db = hz < 100 ? 2f : hz <= 500 ? 1f : hz >= 8000 ? 2f : 0f;
                }
                int requested = Math.round(db * 100f);
                short level = (short) Math.max(range[0], Math.min(range[1], requested));
                musicEqualizer.setBandLevel(band, level);
                saved.put(String.valueOf(band), level);
            }
            prefs.edit().putString("equalizer_levels", saved.toString())
                .putString("equalizer_preset", preset).apply();
            setMusicStatus("Equalização aplicada: " + preset + ".");
            if (playerModuleScreen != null && playerModuleScreen.getVisibility() == View.VISIBLE) {
                buildEqualizerModule();
            }
        } catch (Exception error) {
            setMusicStatus("O dispositivo não conseguiu aplicar esse perfil. Tente outro perfil.");
        }
    }

    private void buildEqualizerModule() {
        playerModuleScreen.removeAllViews();
        Button back = button("‹  Voltar à central");
        playerModuleScreen.addView(back, new LinearLayout.LayoutParams(-1, dp(42)));
        back.setOnClickListener(v -> showPlayerHome());
        TextView heading = text("EQUALIZADOR DE ÁUDIO", 15, Color.rgb(103, 232, 249), true);
        playerModuleScreen.addView(heading, new LinearLayout.LayoutParams(-1, dp(42)));
        if (musicEqualizer == null) {
            TextView unavailable = text("Inicie uma música para ativar o equalizador real do Android. A quantidade de bandas depende do aparelho.", 12,
                Color.rgb(190, 205, 225), false);
            unavailable.setPadding(dp(8), dp(10), dp(8), dp(10));
            playerModuleScreen.addView(unavailable);
            return;
        }
        final short[] range;
        final short bandCount;
        try {
            range = musicEqualizer.getBandLevelRange();
            bandCount = musicEqualizer.getNumberOfBands();
            if (range == null || range.length < 2 || bandCount <= 0 || range[1] < range[0]) {
                throw new IllegalStateException("Equalizador sem bandas válidas.");
            }
        } catch (Exception unavailable) {
            TextView error = text("O equalizador deste aparelho não está disponível nesta sessão. Tente iniciar outra música.",
                12, Color.rgb(190, 205, 225), false);
            playerModuleScreen.addView(error);
            return;
        }
        TextView info = text("Processamento aplicado à sessão de áudio atual • " + bandCount + " bandas disponíveis no dispositivo",
            10, Color.rgb(160, 180, 205), false);
        playerModuleScreen.addView(info);
        Button presets = button("Escolher perfil de equalização");
        LinearLayout.LayoutParams presetParams = new LinearLayout.LayoutParams(-1, dp(42));
        presetParams.topMargin = dp(8);
        playerModuleScreen.addView(presets, presetParams);
        presets.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle("Perfis de equalização")
            .setItems(new String[]{"Flat", "Graves", "Vocal", "Agudos", "Clássico"},
                (dialog, which) -> applyEqualizerPreset(new String[]{"Flat", "Graves", "Vocal", "Agudos", "Clássico"}[which]))
            .show());
        for (short band = 0; band < bandCount; band++) {
            final short bandIndex = band;
            int frequencyHz = musicEqualizer.getCenterFreq(band) / 1000;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView frequency = text(frequencyHz >= 1000 ? (frequencyHz / 1000) + " kHz" : frequencyHz + " Hz",
                11, Color.WHITE, true);
            row.addView(frequency, new LinearLayout.LayoutParams(dp(58), dp(42)));
            SeekBar slider = new SeekBar(this);
            slider.setMax(range[1] - range[0]);
            slider.setProgress(musicEqualizer.getBandLevel(band) - range[0]);
            row.addView(slider, new LinearLayout.LayoutParams(0, dp(42), 1));
            TextView value = text(String.format(java.util.Locale.US, "%.1f dB",
                musicEqualizer.getBandLevel(band) / 100.0), 10, Color.rgb(103, 232, 249), true);
            row.addView(value, new LinearLayout.LayoutParams(dp(52), dp(42)));
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser || musicEqualizer == null) return;
                    short level = (short) (progress + range[0]);
                    saveEqualizerBand(bandIndex, level);
                    value.setText(String.format(java.util.Locale.US, "%.1f dB", level / 100.0));
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) { }
                @Override public void onStopTrackingTouch(SeekBar seekBar) { }
            });
            playerModuleScreen.addView(row);
        }
    }

    private void buildLyricsModule() {
        Button back = button("‹  Voltar à central");
        playerModuleScreen.addView(back, new LinearLayout.LayoutParams(-1, dp(42)));
        back.setOnClickListener(v -> showPlayerHome());
        TextView heading = text("LETRAS DA MÚSICA", 15, Color.rgb(103, 232, 249), true);
        playerModuleScreen.addView(heading, new LinearLayout.LayoutParams(-1, dp(40)));
        currentLyricsUri = currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()
            ? musicUris.get(currentMusicIndex) : null;
        EditText editor = new EditText(this);
        editor.setTextSize(12);
        editor.setTextColor(Color.WHITE);
        editor.setHintTextColor(Color.rgb(125, 145, 170));
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setMinLines(5);
        editor.setMaxLines(9);
        editor.setHint("[00:12.00] Primeira linha\n[00:17.50] Segunda linha\nOu letras sem marcação de tempo");
        editor.setText(currentLyricsUri == null || !trackLyrics.containsKey(currentLyricsUri) ? "" : trackLyrics.get(currentLyricsUri));
        playerModuleScreen.addView(editor, new LinearLayout.LayoutParams(-1, dp(150)));
        Button save = button("SALVAR LETRA");
        playerModuleScreen.addView(save, new LinearLayout.LayoutParams(-1, dp(42)));
        save.setOnClickListener(v -> {
            if (currentLyricsUri == null) {
                setMusicStatus("Selecione ou reproduza uma música antes de salvar a letra.");
                return;
            }
            trackLyrics.put(currentLyricsUri, editor.getText().toString());
            persistMusicCollections();
            renderLyricsAtCurrentPosition();
            setMusicStatus("Letra salva para esta música.");
        });
        lyricsScroll = new ScrollView(this);
        lyricsScroll.setVerticalScrollBarEnabled(false);
        lyricsDisplay = text("A letra sincronizada aparecerá aqui durante a reprodução.", 13,
            Color.rgb(190, 205, 225), false);
        lyricsDisplay.setPadding(dp(10), dp(12), dp(10), dp(12));
        lyricsScroll.addView(lyricsDisplay);
        LinearLayout.LayoutParams lyricsParams = new LinearLayout.LayoutParams(-1, dp(150));
        lyricsParams.topMargin = dp(6);
        playerModuleScreen.addView(lyricsScroll, lyricsParams);
        renderLyricsAtCurrentPosition();
        Button importLrc = button("IMPORTAR ARQUIVO .LRC");
        playerModuleScreen.addView(importLrc, new LinearLayout.LayoutParams(-1, dp(42)));
        importLrc.setOnClickListener(v -> {
            Intent picker = new Intent(this, MusicPickerActivity.class);
            picker.putExtra("mode", "lyrics");
            picker.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(picker);
        });
        playerModuleScreen.addView(text("O nome do arquivo .LRC deve ser igual ao nome da música. A letra será vinculada e sincronizada automaticamente.", 11,
            Color.rgb(150, 170, 195), false));
    }

    private long lyricTimestampMillis(String line) {
        Matcher matcher = Pattern.compile("^\\s*\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?\\]").matcher(line);
        if (!matcher.find()) return -1L;
        try {
            long minutes = Long.parseLong(matcher.group(1));
            long seconds = Long.parseLong(matcher.group(2));
            String fraction = matcher.group(3);
            long millis = fraction == null ? 0L
                : Long.parseLong(fraction.length() == 1 ? fraction + "00"
                    : fraction.length() == 2 ? fraction + "0" : fraction);
            return (minutes * 60L + seconds) * 1000L + millis;
        } catch (Exception ignored) { return -1L; }
    }

    private void renderLyricsAtCurrentPosition() {
        if (lyricsDisplay == null) return;
        String uri = currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()
            ? musicUris.get(currentMusicIndex) : currentLyricsUri;
        String lyrics = uri == null ? "" : trackLyrics.containsKey(uri) ? trackLyrics.get(uri) : "";
        String[] lines = lyrics.split("\\r?\\n");
        if (lines.length == 0 || lyrics.trim().isEmpty()) {
            lyricsDisplay.setText("Nenhuma letra salva para esta música. Adicione a letra acima.");
            return;
        }
        long position = 0L;
        try { if (musicPlayer != null && musicPlayer.isPlaying()) position = musicPlayer.getCurrentPosition(); }
        catch (Exception ignored) { }
        int activeLine = -1;
        for (int i = 0; i < lines.length; i++) {
            long stamp = lyricTimestampMillis(lines[i]);
            if (stamp >= 0 && stamp <= position) activeLine = i;
        }
        SpannableStringBuilder styled = new SpannableStringBuilder();
        for (int i = 0; i < lines.length; i++) {
            int start = styled.length();
            String visible = lines[i].replaceFirst("^\\s*\\[\\d{1,2}:\\d{2}(?:[.:]\\d{1,3})?\\]\\s*", "");
            styled.append(visible);
            if (i < lines.length - 1) styled.append('\n');
            if (i == activeLine) {
                styled.setSpan(new ForegroundColorSpan(Color.rgb(103, 232, 249)), start, styled.length(), 0);
                styled.setSpan(new StyleSpan(Typeface.BOLD), start, styled.length(), 0);
            }
        }
        lyricsDisplay.setText(styled);
        if (activeLine >= 0 && lyricsScroll != null) {
            final int lineToScroll = activeLine;
            lyricsScroll.post(() -> {
                if (lyricsDisplay != null && lyricsScroll != null) {
                    lyricsScroll.smoothScrollTo(0,
                        Math.max(0, lineToScroll * lyricsDisplay.getLineHeight()));
                }
            });
        }
    }

    private final Runnable lyricsSyncTask = new Runnable() {
        @Override public void run() {
            if (musicPlayer != null && musicPlayer.isPlaying()) {
                renderLyricsAtCurrentPosition();
                handler.postDelayed(this, 350L);
            }
        }
    };

    private void startLyricsSynchronization() {
        handler.removeCallbacks(lyricsSyncTask);
        handler.post(lyricsSyncTask);
    }

    private void stopLyricsSynchronization() {
        handler.removeCallbacks(lyricsSyncTask);
    }

    private void setMusicStatus(String message) {
        if (musicStatus != null) musicStatus.setText(message);
    }

    private void updateMusicControls(String message) {
        if (message != null) setMusicStatus(message);
        if (musicPlayButton != null) {
            musicPlayButton.setText(musicPlayer != null && musicPlayer.isPlaying() ? "Ⅱ  Pausar" : "▶  Reproduzir");
        }
        if (panelOpen && playerContent != null && playerContent.getVisibility() == View.VISIBLE) renderMusicPlaylist();
    }

    private void playMusic(int index) {
        if (index < 0 || index >= musicUris.size()) return;
        String selectedUri = musicUris.get(index);
        pendingResumePosition = 0L;
        resumeAfterPrepare = true;
        if (playbackQueue.isEmpty()) {
            playbackQueue.addAll(musicUris);
            if (shuffleEnabled) {
                playbackQueue.remove(selectedUri);
                Collections.shuffle(playbackQueue);
                playbackQueue.add(0, selectedUri);
            }
        }
        if (!playbackQueue.contains(selectedUri)) {
            playbackQueue.clear();
            playbackQueue.addAll(musicUris);
            if (shuffleEnabled) {
                playbackQueue.remove(selectedUri);
                Collections.shuffle(playbackQueue);
                playbackQueue.add(0, selectedUri);
            }
        }
        stopMusicPlayerOnly();
        currentMusicIndex = index;
        try {
            // Não solicita foco de áudio: permite que o som da música se misture ao áudio do jogo.
            musicPlayer = new MediaPlayer();
            musicPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            musicPlayer.setDataSource(this, Uri.parse(musicUris.get(index)));
            musicPlayer.setOnPreparedListener(mp -> {
                attachMusicEqualizer(mp.getAudioSessionId());
                int savedVolume = getSharedPreferences("mediabox_music", MODE_PRIVATE).getInt("player_volume", 80);
                float volume = Math.max(0, Math.min(100, savedVolume)) / 100f;
                try { mp.setVolume(volume, volume); } catch (Exception ignored) { }
                float savedSpeed = getSharedPreferences("mediabox_music", MODE_PRIVATE).getFloat("playback_speed", 1.0f);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try { mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(Math.max(0.5f, Math.min(2.0f, savedSpeed)))); }
                    catch (Exception ignored) { }
                }
                if (pendingResumePosition > 0L) {
                    try { mp.seekTo((int) Math.min(Integer.MAX_VALUE, pendingResumePosition)); } catch (Exception ignored) { }
                    pendingResumePosition = 0L;
                }
                if (resumeAfterPrepare) mp.start();
                currentLyricsUri = musicUris.get(currentMusicIndex);
                recordTrackHistory(currentLyricsUri);
                persistPlaybackSession();
                handler.removeCallbacks(playbackCheckpoint);
                handler.postDelayed(playbackCheckpoint, 5000L);
                updateMusicControls(resumeAfterPrepare ? "Tocando: " + trackTitle(currentLyricsUri)
                    : "Pausado: " + trackTitle(currentLyricsUri));
                startPlaybackProgressUpdates();
                updateForegroundMusicNotification();
                if (resumeAfterPrepare) startLyricsSynchronization();
                if (visualizerBarsView != null && visualizerPermissionGranted) attachMusicVisualizer();
            });
            musicPlayer.setOnCompletionListener(mp -> {
                if (repeatMode == 2) playMusic(currentMusicIndex);
                else playNextMusic();
            });
            musicPlayer.setOnErrorListener((mp, what, extra) -> {
                setMusicStatus("Não foi possível reproduzir este arquivo de áudio.");
                stopMusicPlayerOnly();
                updateForegroundMusicNotification();
                return true;
            });
            setMusicStatus("Carregando: " + musicDisplayName(musicUris.get(index)));
            musicPlayer.prepareAsync();
            renderMusicPlaylist();
        } catch (Exception e) {
            stopMusicPlayerOnly();
            setMusicStatus("Falha ao abrir áudio: " + e.getMessage());
        }
    }

    private void toggleMusicPlayback() {
        if (musicPlayer != null) {
            try {
                if (musicPlayer.isPlaying()) {
                    musicPlayer.pause();
                    handler.removeCallbacks(playbackProgressTask);
                    stopLyricsSynchronization();
                    updateMusicControls("Pausado: " + musicDisplayName(musicUris.get(currentMusicIndex)));
                } else {
                    musicPlayer.start();
                    startPlaybackProgressUpdates();
                    startLyricsSynchronization();
                    updateMusicControls("Tocando: " + musicDisplayName(musicUris.get(currentMusicIndex)));
                }
                persistPlaybackSession();
                updateForegroundMusicNotification();
                return;
            } catch (Exception ignored) { }
        }
        if (currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()) playMusic(currentMusicIndex);
        else if (!musicUris.isEmpty()) playMusic(0);
        else setMusicStatus("Adicione músicas para começar.");
    }

    private void playNextMusic() {
        if (playbackQueue.isEmpty()) playbackQueue.addAll(musicUris);
        if (playbackQueue.isEmpty()) { setMusicStatus("Sua biblioteca está vazia."); return; }
        String currentUri = currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()
            ? musicUris.get(currentMusicIndex) : null;
        int position = currentUri == null ? -1 : playbackQueue.indexOf(currentUri);
        if (repeatMode == 1 && position == playbackQueue.size() - 1) {
            playMusic(musicUris.indexOf(playbackQueue.get(0)));
            return;
        }
        if (position == playbackQueue.size() - 1 && repeatMode == 0) {
            stopMusicPlayerOnly();
            currentMusicIndex = -1;
            getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
                .remove("session_uri").remove("session_position").remove("session_playing")
                .remove("session_queue").apply();
            updateMusicControls("Fim da fila de reprodução.");
            updateForegroundMusicNotification();
            return;
        }
        int nextPosition = (position + 1) % playbackQueue.size();
        int nextIndex = musicUris.indexOf(playbackQueue.get(nextPosition));
        if (nextIndex >= 0) playMusic(nextIndex);
    }

    private void playPreviousMusic() {
        if (playbackQueue.isEmpty()) playbackQueue.addAll(musicUris);
        if (playbackQueue.isEmpty()) { setMusicStatus("Sua biblioteca está vazia."); return; }
        String currentUri = currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()
            ? musicUris.get(currentMusicIndex) : null;
        int position = currentUri == null ? -1 : playbackQueue.indexOf(currentUri);
        int previousPosition = position <= 0 ? playbackQueue.size() - 1 : position - 1;
        int previousIndex = musicUris.indexOf(playbackQueue.get(previousPosition));
        if (previousIndex >= 0) playMusic(previousIndex);
    }

    private void stopMusicPlayerOnly() {
        stopLyricsSynchronization();
        handler.removeCallbacks(playbackProgressTask);
        handler.removeCallbacks(playbackCheckpoint);
        releaseMusicVisualizer();
        if (musicEqualizer != null) {
            try { musicEqualizer.setEnabled(false); musicEqualizer.release(); } catch (Exception ignored) { }
            musicEqualizer = null;
        }
        if (musicPlayer != null) {
            try { musicPlayer.setOnCompletionListener(null); musicPlayer.stop(); } catch (Exception ignored) { }
            try { musicPlayer.release(); } catch (Exception ignored) { }
            musicPlayer = null;
        }
    }

    private void stopMusicPlayback() {
        persistPlaybackSession();
        if (currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()) {
            getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
                .putBoolean("session_playing", false).apply();
        }
        stopMusicPlayerOnly();
    }

    private void updateForegroundMusicNotification() {
        // Atualiza apenas a notificação obrigatória e genérica do serviço.
        // Título, capa e controles da música permanecem exclusivamente no painel flutuante.
        updateMediaSessionState();
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
    }


    private void registerAudioBecomingNoisyReceiver() {
        audioBecomingNoisyReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (!AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) return;
                if (musicPlayer != null) {
                    try {
                        if (musicPlayer.isPlaying()) {
                            musicPlayer.pause();
                            handler.removeCallbacks(playbackProgressTask);
                            stopLyricsSynchronization();
                            persistPlaybackSession();
                            updateMusicControls("Pausado porque o fone foi desconectado.");
                            updateForegroundMusicNotification();
                        }
                    } catch (Exception ignored) { }
                }
            }
        };
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(audioBecomingNoisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(audioBecomingNoisyReceiver, filter);
    }

    private PendingIntent musicServiceAction(String action, int requestCode) {
        Intent command = new Intent(this, FloatingOverlayService.class);
        command.setAction(action);
        return PendingIntent.getService(this, requestCode, command,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }


    private String formatPlaybackTime(int millis) {
        int totalSeconds = Math.max(0, millis) / 1000;
        return String.format(java.util.Locale.getDefault(), "%d:%02d",
            totalSeconds / 60, totalSeconds % 60);
    }

    private void startPlaybackProgressUpdates() {
        handler.removeCallbacks(playbackProgressTask);
        if (musicPlayer != null && musicSeekBar != null && playbackTimeText != null) {
            handler.post(playbackProgressTask);
        }
    }

    private void updatePlaybackProgressNow() {
        if (musicPlayer == null || musicSeekBar == null || playbackTimeText == null) return;
        try {
            int duration = Math.max(0, musicPlayer.getDuration());
            int position = Math.max(0, musicPlayer.getCurrentPosition());
            musicSeekBar.setMax(Math.max(1, duration));
            musicSeekBar.setProgress(Math.min(position, duration));
            playbackTimeText.setText(formatPlaybackTime(position) + " / " + formatPlaybackTime(duration));
        } catch (Exception ignored) { }
    }

    private void registerMusicFeatureReceiver() {
        musicFeatureReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                String mode = intent.getStringExtra(MusicFeaturePermissionActivity.EXTRA_MODE);
                boolean granted = intent.getBooleanExtra(MusicFeaturePermissionActivity.EXTRA_GRANTED, false);
                if ("visualizer".equals(mode)) {
                    visualizerPermissionGranted = granted;
                    if (playerModuleScreen != null && playerModuleScreen.getVisibility() == View.VISIBLE) {
                        buildVisualizerModule();
                    }
                } else if ("cover".equals(mode) && granted) {
                    applySelectedMusicCover(
                        intent.getStringExtra(MusicFeaturePermissionActivity.EXTRA_TRACK_URI),
                        intent.getStringExtra(MusicFeaturePermissionActivity.EXTRA_SELECTED_URI));
                }
            }
        };
        IntentFilter filter = new IntentFilter(MusicFeaturePermissionActivity.ACTION_RESULT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(musicFeatureReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(musicFeatureReceiver, filter);
    }

    private void launchMusicFeature(String mode, String trackUri) {
        Intent intent = new Intent(this, MusicFeaturePermissionActivity.class);
        intent.putExtra(MusicFeaturePermissionActivity.EXTRA_MODE, mode);
        intent.putExtra(MusicFeaturePermissionActivity.EXTRA_TRACK_URI, trackUri == null ? "" : trackUri);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(intent); }
        catch (Exception error) { setMusicStatus("Não foi possível abrir este recurso: " + error.getMessage()); }
    }

    private void requestMusicCover(String trackUri) {
        launchMusicFeature("cover", trackUri);
    }

    private void applySelectedMusicCover(String trackUri, String selectedUri) {
        if (trackUri == null || selectedUri == null || !musicUris.contains(trackUri)) return;
        mediaImports.execute(() -> {
            File target = null;
            try {
                File directory = new File(getFilesDir(), "music-library/covers");
                if (!directory.exists() && !directory.mkdirs()) throw new Exception("Não foi possível criar a pasta de capas.");
                target = new File(directory, UUID.randomUUID().toString() + ".img");
                File temporary = new File(directory, target.getName() + ".part");
                long total = 0L;
                try (InputStream in = getContentResolver().openInputStream(Uri.parse(selectedUri));
                     FileOutputStream out = new FileOutputStream(temporary)) {
                    if (in == null) throw new Exception("Imagem indisponível.");
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        total += count;
                        if (total > 8L * 1024L * 1024L) throw new Exception("A imagem ultrapassa o limite de 8 MB.");
                        out.write(buffer, 0, count);
                    }
                    out.getFD().sync();
                }
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(temporary.getAbsolutePath(), bounds);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                        || bounds.outWidth > 12000 || bounds.outHeight > 12000) {
                    temporary.delete();
                    throw new Exception("O arquivo selecionado não é uma imagem válida.");
                }
                if (!temporary.renameTo(target)) {
                    temporary.delete();
                    throw new Exception("Não foi possível salvar a capa.");
                }
                final File savedTarget = target;
                handler.post(() -> {
                    JSONObject metadata = metadataFor(trackUri);
                    String oldPath = metadata.optString("coverPath", "");
                    try {
                        metadata.put("coverPath", savedTarget.getAbsolutePath());
                        musicMetadata.put(trackUri, metadata);
                        persistMusicPlaylist();
                        renderMusicPlaylist();
                        if (!oldPath.isEmpty() && !oldPath.equals(savedTarget.getAbsolutePath())) {
                            File old = new File(oldPath);
                            if (old.isFile()) old.delete();
                        }
                        setMusicStatus("Capa personalizada salva.");
                    } catch (Exception error) {
                        savedTarget.delete();
                        setMusicStatus("Não foi possível aplicar a capa.");
                    }
                });
            } catch (Exception error) {
                if (target != null && target.exists()) target.delete();
                handler.post(() -> setMusicStatus("Falha ao importar capa: " + error.getMessage()));
            }
        });
    }

    private void recordTrackHistory(String uri) {
        if (uri == null || uri.isEmpty()) return;
        if (!playbackHistory.isEmpty()
                && uri.equals(playbackHistory.get(playbackHistory.size() - 1).optString("uri", ""))) {
            JSONObject last = playbackHistory.get(playbackHistory.size() - 1);
            try { last.put("playedAt", System.currentTimeMillis()); } catch (Exception ignored) { }
        } else {
            JSONObject entry = new JSONObject();
            try {
                entry.put("uri", uri);
                entry.put("title", trackTitle(uri));
                entry.put("playedAt", System.currentTimeMillis());
                playbackHistory.add(entry);
            } catch (Exception ignored) { }
        }
        while (playbackHistory.size() > 100) playbackHistory.remove(0);
        persistMusicPlaylist();
    }


    private void buildPlaylistsModule() {
        playerModuleScreen.removeAllViews();
        addModuleBackButton();
        playerModuleScreen.addView(text("MINHAS PLAYLISTS", 15,
            Color.rgb(103, 232, 249), true), new LinearLayout.LayoutParams(-1, dp(38)));
        Button create = button("＋ Criar playlist");
        playerModuleScreen.addView(create, new LinearLayout.LayoutParams(-1, dp(42)));
        create.setOnClickListener(v -> createMusicPlaylist());
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        playerModuleScreen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (musicPlaylists.isEmpty()) {
            list.addView(text("Nenhuma playlist criada. Crie uma para organizar suas músicas.",
                12, Color.rgb(190, 205, 225), false));
            return;
        }
        for (String name : new ArrayList<>(musicPlaylists.keySet())) {
            ArrayList<String> tracks = musicPlaylists.get(name);
            int count = tracks == null ? 0 : tracks.size();
            Button item = button(name + "  •  " + count + " faixa(s)");
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(46));
            p.bottomMargin = dp(5);
            list.addView(item, p);
            item.setOnClickListener(v -> showPlaylistActions(name));
        }
    }

    private void buildFavoritesModule() {
        playerModuleScreen.removeAllViews();
        addModuleBackButton();
        playerModuleScreen.addView(text("MÚSICAS FAVORITAS", 15,
            Color.rgb(103, 232, 249), true), new LinearLayout.LayoutParams(-1, dp(38)));
        Button playAll = button("▶  Reproduzir favoritos");
        playerModuleScreen.addView(playAll, new LinearLayout.LayoutParams(-1, dp(42)));
        playAll.setOnClickListener(v -> playFavorites());
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        playerModuleScreen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        int count = 0;
        for (String uri : new ArrayList<>(favoriteMusicUris)) {
            if (!musicUris.contains(uri)) continue;
            count++;
            Button item = button("♥  " + trackTitle(uri));
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(44));
            p.bottomMargin = dp(5);
            list.addView(item, p);
            item.setOnClickListener(v -> {
                playbackQueue.clear();
                for (String favorite : favoriteMusicUris) {
                    if (musicUris.contains(favorite)) playbackQueue.add(favorite);
                }
                playMusic(musicUris.indexOf(uri));
            });
            item.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this).setTitle(trackTitle(uri))
                    .setItems(new String[]{"Reproduzir", "Remover dos favoritos"}, (d, choice) -> {
                        if (choice == 0) {
                            playbackQueue.clear();
                            for (String favorite : favoriteMusicUris) {
                                if (musicUris.contains(favorite)) playbackQueue.add(favorite);
                            }
                            playMusic(musicUris.indexOf(uri));
                        } else {
                            toggleFavorite(uri);
                            buildFavoritesModule();
                        }
                    }).show();
                return true;
            });
        }
        if (count == 0) {
            list.addView(text("Você ainda não adicionou músicas aos favoritos.",
                12, Color.rgb(190, 205, 225), false));
        }
    }

    private void buildHistoryModule() {
        playerModuleScreen.removeAllViews();
        addModuleBackButton();
        playerModuleScreen.addView(text("REPRODUÇÕES RECENTES", 15, Color.rgb(103, 232, 249), true),
            new LinearLayout.LayoutParams(-1, dp(38)));
        Button clear = button("Limpar histórico");
        playerModuleScreen.addView(clear, new LinearLayout.LayoutParams(-1, dp(40)));
        clear.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Limpar histórico?")
            .setMessage("Esta ação remove somente o histórico, não apaga músicas.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Limpar", (d, w) -> {
                playbackHistory.clear();
                persistMusicPlaylist();
                buildHistoryModule();
            }).show());
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        playerModuleScreen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (playbackHistory.isEmpty()) {
            list.addView(text("As músicas reproduzidas aparecerão aqui.", 12,
                Color.rgb(190, 205, 225), false));
            return;
        }
        ArrayList<String> historyQueue = new ArrayList<>();
        for (JSONObject entry : playbackHistory) {
            String historyUri = entry.optString("uri", "");
            File historyFile = fileFromMusicUri(historyUri);
            if (historyFile != null && historyFile.isFile() && !historyQueue.contains(historyUri)) {
                historyQueue.add(historyUri);
            }
        }
        for (int i = playbackHistory.size() - 1; i >= 0; i--) {
            JSONObject entry = playbackHistory.get(i);
            String uri = entry.optString("uri", "");
            File historyFile = fileFromMusicUri(uri);
            boolean available = historyFile != null && historyFile.isFile();
            Button item = button(entry.optString("title", musicDisplayName(uri))
                + (available ? "" : "  •  arquivo indisponível"));
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            item.setEnabled(available);
            list.addView(item, new LinearLayout.LayoutParams(-1, dp(44)));
            item.setOnClickListener(v -> {
                if (!available) {
                    setMusicStatus("O registro existe, mas o arquivo de áudio não está mais armazenado.");
                    return;
                }
                // Se a faixa estiver na lixeira, restaura antes de reproduzir.
                String playableUri = uri;
                if (musicTrashUris.contains(uri)) {
                    playableUri = restoreTrashItem(uri);
                    if (playableUri == null) return;
                    for (int q = 0; q < historyQueue.size(); q++) {
                        if (uri.equals(historyQueue.get(q))) historyQueue.set(q, playableUri);
                    }
                }
                int index = musicUris.indexOf(playableUri);
                if (index < 0) {
                    setMusicStatus("Não foi possível localizar o arquivo para reprodução.");
                    return;
                }
                playbackQueue.clear();
                for (String queuedUri : historyQueue) {
                    if (musicUris.contains(queuedUri) && !playbackQueue.contains(queuedUri)) {
                        playbackQueue.add(queuedUri);
                    }
                }
                if (!playbackQueue.contains(playableUri)) playbackQueue.add(0, playableUri);
                playMusic(index);
            });
        }
    }

    private void showPlaybackQueueDialog() {
        if (playbackQueue.isEmpty()) playbackQueue.addAll(musicUris);
        ArrayList<String> queue = new ArrayList<>();
        for (String uri : playbackQueue) if (musicUris.contains(uri) && !queue.contains(uri)) queue.add(uri);
        if (queue.isEmpty()) {
            setMusicStatus("Adicione músicas à biblioteca para montar a fila.");
            return;
        }
        String[] labels = new String[queue.size()];
        for (int i = 0; i < queue.size(); i++) {
            String uri = queue.get(i);
            labels[i] = (i + 1) + ". " + (uri.equals(currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()
                ? musicUris.get(currentMusicIndex) : "") ? "▶  " : "") + trackTitle(uri);
        }
        new AlertDialog.Builder(this).setTitle("Fila de reprodução • " + queue.size() + " faixa(s)")
            .setItems(labels, (dialog, which) -> {
                String selected = queue.get(which);
                String[] actions = new String[]{"Reproduzir agora", "Mover para o início da fila", "Remover da fila"};
                new AlertDialog.Builder(this).setTitle(trackTitle(selected)).setItems(actions, (d, action) -> {
                    if (action == 0) {
                        int index = musicUris.indexOf(selected);
                        if (index >= 0) playMusic(index);
                    } else if (action == 1) {
                        playbackQueue.remove(selected);
                        String current = currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()
                            ? musicUris.get(currentMusicIndex) : null;
                        int insertion = current != null && !current.equals(selected) && playbackQueue.contains(current)
                            ? playbackQueue.indexOf(current) + 1 : 0;
                        playbackQueue.add(Math.min(insertion, playbackQueue.size()), selected);
                        persistMusicPlaylist();
                        persistPlaybackSession();
                        setMusicStatus("Faixa movida para o início da fila.");
                    } else {
                        playbackQueue.remove(selected);
                        persistMusicPlaylist();
                        persistPlaybackSession();
                        setMusicStatus("Faixa removida da fila.");
                    }
                }).show();
            }).setNegativeButton("Fechar", null).show();
    }

    private void addModuleBackButton() {
        Button back = button("‹  Voltar à central");
        playerModuleScreen.addView(back, new LinearLayout.LayoutParams(-1, dp(42)));
        back.setOnClickListener(v -> showPlayerHome());
    }

    private void buildSleepTimerModule() {
        playerModuleScreen.removeAllViews();
        addModuleBackButton();
        playerModuleScreen.addView(text("TEMPORIZADOR DE DESLIGAMENTO", 14,
            Color.rgb(103, 232, 249), true), new LinearLayout.LayoutParams(-1, dp(42)));
        TextView status = text("Sem temporizador ativo.", 12, Color.rgb(190, 205, 225), false);
        playerModuleScreen.addView(status, new LinearLayout.LayoutParams(-1, dp(38)));
        int[] minutes = new int[]{15, 30, 45, 60, 90};
        for (int value : minutes) {
            Button option = button("Parar reprodução em " + value + " minutos");
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(44));
            p.bottomMargin = dp(5);
            playerModuleScreen.addView(option, p);
            option.setOnClickListener(v -> {
                scheduleSleepTimer(value * 60L * 1000L);
                status.setText("Temporizador ativo: " + value + " minutos.");
            });
        }
        Button custom = button("Definir tempo personalizado");
        LinearLayout.LayoutParams customParams = new LinearLayout.LayoutParams(-1, dp(44));
        customParams.bottomMargin = dp(5);
        playerModuleScreen.addView(custom, customParams);
        custom.setOnClickListener(v -> {
            EditText minutesInput = new EditText(this);
            minutesInput.setSingleLine(true);
            minutesInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            minutesInput.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(3)
            });
            minutesInput.setSelectAllOnFocus(true);
            minutesInput.setHint("Minutos (1 a 720)");
            AlertDialog timerDialog = new AlertDialog.Builder(this)
                .setTitle("Temporizador personalizado")
                .setView(minutesInput)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Iniciar", null)
                .create();
            timerDialog.setOnShowListener(dialog -> {
                Button start = timerDialog.getButton(AlertDialog.BUTTON_POSITIVE);
                start.setOnClickListener(buttonView -> {
                    String raw = minutesInput.getText() == null
                        ? "" : minutesInput.getText().toString().trim();
                    if (raw.isEmpty()) {
                        minutesInput.setError("Digite os minutos.");
                        return;
                    }
                    final int value;
                    try {
                        value = Integer.parseInt(raw);
                    } catch (NumberFormatException invalidNumber) {
                        minutesInput.setError("Digite um número válido.");
                        return;
                    }
                    if (value < 1 || value > 720) {
                        minutesInput.setError("Use um valor entre 1 e 720 minutos.");
                        return;
                    }
                    scheduleSleepTimer(value * 60_000L);
                    if (status != null) status.setText("Temporizador ativo: " + value + " minutos.");
                    timerDialog.dismiss();
                });
            });
            timerDialog.show();
        });
        Button cancel = button("Cancelar temporizador");
        playerModuleScreen.addView(cancel, new LinearLayout.LayoutParams(-1, dp(44)));
        cancel.setOnClickListener(v -> {
            sleepTimerDeadline = 0L;
            getSharedPreferences("mediabox_music", MODE_PRIVATE).edit().putLong("sleep_timer_deadline", 0L).apply();
            handler.removeCallbacks(sleepTimerTick);
            status.setText("Temporizador cancelado.");
            setMusicStatus("Temporizador cancelado.");
        });
        if (sleepTimerDeadline > System.currentTimeMillis()) {
            long remaining = (sleepTimerDeadline - System.currentTimeMillis()) / 60000L;
            status.setText("Temporizador ativo: aproximadamente " + remaining + " minuto(s).");
        }
    }

    private void scheduleSleepTimer(long durationMillis) {
        sleepTimerDeadline = System.currentTimeMillis() + durationMillis;
        getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
            .putLong("sleep_timer_deadline", sleepTimerDeadline).apply();
        handler.removeCallbacks(sleepTimerTick);
        handler.post(sleepTimerTick);
        setMusicStatus("Temporizador programado.");
    }

    private final Runnable sleepTimerTick = new Runnable() {
        @Override public void run() {
            if (sleepTimerDeadline <= 0L) return;
            long remaining = sleepTimerDeadline - System.currentTimeMillis();
            if (remaining <= 0L) {
                sleepTimerDeadline = 0L;
                getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
                    .putLong("sleep_timer_deadline", 0L).apply();
                persistPlaybackSession();
                getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
                    .putBoolean("session_playing", false).apply();
                stopMusicPlayerOnly();
                updateForegroundMusicNotification();
                setMusicStatus("Temporizador concluído. Reprodução pausada.");
                Toast.makeText(FloatingOverlayService.this,
                    "MEDIABOX: temporizador concluído.", Toast.LENGTH_LONG).show();
                return;
            }
            handler.postDelayed(this, Math.min(1000L, remaining));
        }
    };

    private void restoreSleepTimer() {
        handler.removeCallbacks(sleepTimerTick);
        sleepTimerDeadline = getSharedPreferences("mediabox_music", MODE_PRIVATE)
            .getLong("sleep_timer_deadline", 0L);
        if (sleepTimerDeadline > System.currentTimeMillis()) {
            handler.post(sleepTimerTick);
        } else if (sleepTimerDeadline != 0L) {
            sleepTimerDeadline = 0L;
            getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
                .putLong("sleep_timer_deadline", 0L).apply();
        }
    }

    private long calculateMusicStorageBytes() {
        LinkedHashSet<String> paths = new LinkedHashSet<>();
        ArrayList<String> storedUris = new ArrayList<>(musicUris);
        storedUris.addAll(musicTrashUris);
        for (String uri : storedUris) {
            File file = fileFromMusicUri(uri);
            if (file != null && file.isFile()) paths.add(file.getAbsolutePath());
        }
        for (JSONObject metadata : musicMetadata.values()) {
            String coverPath = metadata.optString("coverPath", "");
            if (!coverPath.isEmpty()) {
                File cover = new File(coverPath);
                if (cover.isFile()) paths.add(cover.getAbsolutePath());
            }
        }
        long total = 0L;
        for (String path : paths) {
            File file = new File(path);
            if (file.isFile()) total += Math.max(0L, file.length());
        }
        return total;
    }

    private String formatStorageSize(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private int reconcileMusicLibrary() {
        String currentUri = currentMusicIndex >= 0 && currentMusicIndex < musicUris.size()
            ? musicUris.get(currentMusicIndex) : null;
        ArrayList<String> validTracks = new ArrayList<>();
        ArrayList<String> validTrash = new ArrayList<>();
        int missing = 0;
        for (String uri : musicUris) {
            File file = fileFromMusicUri(uri);
            if (file != null && file.isFile() && file.canRead()) validTracks.add(uri);
            else missing++;
        }
        for (String uri : musicTrashUris) {
            File file = fileFromMusicUri(uri);
            if (file != null && file.isFile()) validTrash.add(uri);
        }
        musicUris.clear();
        musicUris.addAll(validTracks);
        musicTrashUris.clear();
        musicTrashUris.addAll(validTrash);
        favoriteMusicUris.retainAll(validTracks);
        for (ArrayList<String> tracks : musicPlaylists.values()) {
            for (String uri : new ArrayList<>(tracks)) if (!validTracks.contains(uri)) tracks.remove(uri);
        }
        trackLyrics.keySet().retainAll(validTracks);
        LinkedHashSet<String> validMetadata = new LinkedHashSet<>(validTracks);
        validMetadata.addAll(validTrash);
        musicMetadata.keySet().retainAll(validMetadata);
        // Histórico é independente da biblioteca: manter registros cujos arquivos ainda
        // existem, inclusive os que estão na lixeira.
        for (int i = playbackHistory.size() - 1; i >= 0; i--) {
            String historyUri = playbackHistory.get(i).optString("uri", "");
            File historyFile = fileFromMusicUri(historyUri);
            if (historyFile == null || !historyFile.isFile()) playbackHistory.remove(i);
        }
        for (String uri : new ArrayList<>(playbackQueue)) if (!validTracks.contains(uri)) playbackQueue.remove(uri);
        currentMusicIndex = currentUri == null ? -1 : musicUris.indexOf(currentUri);
        if (currentUri != null && currentMusicIndex < 0) {
            stopMusicPlayerOnly();
            getSharedPreferences("mediabox_music", MODE_PRIVATE).edit()
                .remove("session_uri").remove("session_position").remove("session_playing")
                .remove("session_queue").apply();
            setMusicStatus("A faixa atual não está mais disponível na biblioteca.");
        }
        persistMusicPlaylist();
        renderMusicPlaylist();
        updateForegroundMusicNotification();
        return missing;
    }

    private void buildPlayerSettingsModule() {
        addModuleBackButton();
        playerModuleScreen.addView(text("CONFIGURAÇÕES DO REPRODUTOR", 14,
            Color.rgb(103, 232, 249), true), new LinearLayout.LayoutParams(-1, dp(42)));
        android.content.SharedPreferences prefs = getSharedPreferences("mediabox_music", MODE_PRIVATE);
        CheckBox resume = new CheckBox(this);
        resume.setText("Retomar a última faixa quando o serviço voltar");
        resume.setTextColor(Color.WHITE);
        resume.setTextSize(12);
        resume.setChecked(prefs.getBoolean("resume_last_track", true));
        playerModuleScreen.addView(resume, new LinearLayout.LayoutParams(-1, dp(52)));
        resume.setOnCheckedChangeListener((button, checked) ->
            prefs.edit().putBoolean("resume_last_track", checked).apply());
        TextView storageInfo = text("Armazenamento da biblioteca: " + formatStorageSize(calculateMusicStorageBytes()),
            11, Color.rgb(190, 205, 225), false);
        storageInfo.setPadding(dp(8), dp(8), dp(8), dp(8));
        playerModuleScreen.addView(storageInfo, new LinearLayout.LayoutParams(-1, dp(38)));
        Button verifyLibrary = button("Verificar e corrigir biblioteca");
        playerModuleScreen.addView(verifyLibrary, new LinearLayout.LayoutParams(-1, dp(42)));
        verifyLibrary.setOnClickListener(v -> {
            int missing = reconcileMusicLibrary();
            storageInfo.setText("Armazenamento da biblioteca: " + formatStorageSize(calculateMusicStorageBytes()));
            setMusicStatus(missing == 0 ? "Biblioteca verificada: nenhum arquivo ausente."
                : "Verificação concluída: " + missing + " referência(s) ausente(s) removida(s). Os arquivos restantes não foram apagados.");
        });
        CheckBox keepPosition = new CheckBox(this);
        keepPosition.setText("Salvar posição da reprodução automaticamente");
        keepPosition.setTextColor(Color.WHITE);
        keepPosition.setTextSize(12);
        keepPosition.setChecked(prefs.getBoolean("save_playback_position", true));
        playerModuleScreen.addView(keepPosition, new LinearLayout.LayoutParams(-1, dp(52)));
        keepPosition.setOnCheckedChangeListener((button, checked) ->
            prefs.edit().putBoolean("save_playback_position", checked).apply());
        TextView speedHeading = text("VELOCIDADE DE REPRODUÇÃO", 10, Color.rgb(160, 180, 205), true);
        playerModuleScreen.addView(speedHeading, new LinearLayout.LayoutParams(-1, dp(22)));
        SeekBar speedBar = new SeekBar(this);
        speedBar.setMax(150);
        float currentSpeed = prefs.getFloat("playback_speed", 1.0f);
        speedBar.setProgress(Math.max(0, Math.min(150, Math.round((currentSpeed - 0.5f) * 100f))));
        playerModuleScreen.addView(speedBar, new LinearLayout.LayoutParams(-1, dp(34)));
        TextView speedValue = text(String.format(java.util.Locale.US, "%.2fx", currentSpeed), 11,
            Color.rgb(103, 232, 249), true);
        playerModuleScreen.addView(speedValue, new LinearLayout.LayoutParams(-1, dp(24)));
        speedBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                float speed = 0.5f + progress / 100f;
                speedValue.setText(String.format(java.util.Locale.US, "%.2fx", speed));
                applyPlaybackSpeed(speed);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        TextView note = text("A música não solicita foco de áudio exclusivo, permitindo a mistura com o áudio de jogos quando o Android e o outro aplicativo permitem.", 11,
            Color.rgb(170, 190, 215), false);
        note.setPadding(dp(8), dp(10), dp(8), dp(10));
        playerModuleScreen.addView(note);
        Button clear = button("Apagar histórico de reprodução");
        playerModuleScreen.addView(clear, new LinearLayout.LayoutParams(-1, dp(44)));
        clear.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Apagar histórico?")
            .setNegativeButton("Cancelar", null).setPositiveButton("Apagar", (d, w) -> {
                playbackHistory.clear();
                persistMusicPlaylist();
                setMusicStatus("Histórico apagado.");
            }).show());
    }

    private void buildVisualizerModule() {
        playerModuleScreen.removeAllViews();
        addModuleBackButton();
        playerModuleScreen.addView(text("VISUALIZADOR DE ÁUDIO", 15,
            Color.rgb(103, 232, 249), true), new LinearLayout.LayoutParams(-1, dp(42)));
        if (musicPlayer == null) {
            playerModuleScreen.addView(text("Inicie uma música para visualizar o sinal de áudio.", 12,
                Color.rgb(190, 205, 225), false));
            return;
        }
        if (!visualizerPermissionGranted && Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            playerModuleScreen.addView(text("O Android exige a permissão de áudio para capturar a forma de onda da sessão do reprodutor. Ela será solicitada somente quando você abrir este módulo.", 11,
                Color.rgb(190, 205, 225), false));
            Button grant = button("Autorizar visualizador");
            playerModuleScreen.addView(grant, new LinearLayout.LayoutParams(-1, dp(44)));
            grant.setOnClickListener(v -> launchMusicFeature("visualizer", null));
            return;
        }
        visualizerPermissionGranted = true;
        visualizerBarsView = new VisualizerBarsView(this);
        LinearLayout.LayoutParams viewParams = new LinearLayout.LayoutParams(-1, dp(180));
        viewParams.topMargin = dp(14);
        playerModuleScreen.addView(visualizerBarsView, viewParams);
        TextView description = text("Visualização da forma de onda da sessão de áudio atual.", 11,
            Color.rgb(160, 180, 205), false);
        playerModuleScreen.addView(description);
        attachMusicVisualizer();
    }

    private void attachMusicVisualizer() {
        releaseMusicVisualizer();
        if (musicPlayer == null || visualizerBarsView == null || !visualizerPermissionGranted) return;
        try {
            musicVisualizer = new Visualizer(musicPlayer.getAudioSessionId());
            int[] range = Visualizer.getCaptureSizeRange();
            musicVisualizer.setCaptureSize(range[1]);
            musicVisualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override public void onWaveFormDataCapture(Visualizer visualizer, byte[] waveform, int samplingRate) {
                    byte[] copy = waveform.clone();
                    handler.post(() -> {
                        if (visualizerBarsView != null) visualizerBarsView.setWaveform(copy);
                    });
                }
                @Override public void onFftDataCapture(Visualizer visualizer, byte[] fft, int samplingRate) { }
            }, Math.max(Visualizer.getMaxCaptureRate() / 2, 1000), true, false);
            musicVisualizer.setEnabled(true);
        } catch (Exception error) {
            releaseMusicVisualizer();
            setMusicStatus("Visualizador indisponível neste dispositivo: " + error.getMessage());
        }
    }

    private void releaseMusicVisualizer() {
        if (musicVisualizer != null) {
            try { musicVisualizer.setEnabled(false); } catch (Exception ignored) { }
            try { musicVisualizer.release(); } catch (Exception ignored) { }
            musicVisualizer = null;
        }
        if (visualizerBarsView != null) visualizerBarsView.setWaveform(new byte[0]);
    }

    private final class VisualizerBarsView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private byte[] waveform = new byte[0];
        VisualizerBarsView(Context context) {
            super(context);
            setBackground(background(Color.rgb(7, 15, 29), Color.rgb(37, 83, 119), 14));
        }
        void setWaveform(byte[] value) { waveform = value == null ? new byte[0] : value; invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (waveform.length == 0) return;
            int bars = Math.min(48, waveform.length / 2);
            float cell = getWidth() / (float) Math.max(1, bars);
            paint.setColor(Color.rgb(56, 189, 248));
            paint.setStrokeWidth(Math.max(dp(2), cell * 0.58f));
            for (int i = 0; i < bars; i++) {
                int sample = waveform[i * waveform.length / bars] & 0xff;
                float amplitude = Math.abs(sample - 128) / 128f;
                float height = Math.max(dp(3), amplitude * getHeight() * 0.88f);
                float x = cell * i + cell / 2f;
                canvas.drawLine(x, (getHeight() - height) / 2f,
                    x, (getHeight() + height) / 2f, paint);
            }
        }
    }

    private void persistPlaybackSession() {
        android.content.SharedPreferences prefs = getSharedPreferences("mediabox_music", MODE_PRIVATE);
        if (musicPlayer == null || currentMusicIndex < 0 || currentMusicIndex >= musicUris.size()) return;
        String uri = musicUris.get(currentMusicIndex);
        int position = 0;
        boolean playing = false;
        try {
            if (musicPlayer != null) {
                position = musicPlayer.getCurrentPosition();
                playing = musicPlayer.isPlaying();
            }
        } catch (Exception ignored) { }
        JSONArray queue = new JSONArray();
        for (String item : playbackQueue) queue.put(item);
        android.content.SharedPreferences.Editor edit = prefs.edit()
            .putString("session_uri", uri)
            .putInt("session_position", position)
            .putBoolean("session_playing", playing)
            .putString("session_queue", queue.toString())
            .putString("playback_queue", queue.toString());
        if (prefs.getBoolean("save_playback_position", true)) edit.apply();
        else edit.putInt("session_position", 0).apply();
    }

    private void restorePlaybackSession() {
        android.content.SharedPreferences prefs = getSharedPreferences("mediabox_music", MODE_PRIVATE);
        if (!prefs.getBoolean("resume_last_track", true)) return;
        String uri = prefs.getString("session_uri", "");
        int index = musicUris.indexOf(uri);
        if (index < 0) return;
        playbackQueue.clear();
        try {
            JSONArray queue = new JSONArray(prefs.getString("session_queue", "[]"));
            for (int i = 0; i < queue.length(); i++) {
                String item = queue.optString(i, "");
                if (musicUris.contains(item) && !playbackQueue.contains(item)) playbackQueue.add(item);
            }
        } catch (Exception ignored) { }
        if (playbackQueue.isEmpty()) playbackQueue.addAll(musicUris);
        long savedPosition = Math.max(0L, prefs.getInt("session_position", 0));
        boolean wasPlaying = prefs.getBoolean("session_playing", false);
        playMusic(index);
        pendingResumePosition = savedPosition;
        resumeAfterPrepare = wasPlaying;
        setMusicStatus(wasPlaying ? "Restaurando última reprodução..." : "Última faixa recuperada.");
    }


    private void carregarPrevia() {
        String link = linkInput == null ? "" : linkInput.getText().toString().trim();
        if (link.isEmpty()) { setStatus("Cole o link do vídeo primeiro."); return; }
        setBusy(true, "Buscando prévia no servidor...");
        network.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("url", link);
                JSONObject result = requestJson("POST", "/preview/link", payload);
                String media = result.optString("media_url", "");
                String title = result.optString("title", "Vídeo");
                if (media.isEmpty()) throw new Exception("O servidor não retornou uma prévia reproduzível.");
                String mediaUrl = media.startsWith("http") ? media : BASE_URL + media;
                handler.post(() -> {
                    if (!panelOpen || videoPreview == null) return;
                    titleText.setText(title);
                    MediaController controls = new MediaController(this);
                    controls.setAnchorView(videoPreview);
                    videoPreview.setMediaController(controls);
                    videoPreview.setOnPreparedListener(mp -> {
                        mp.setVolume(0f, 0f);
                        int videoWidth = mp.getVideoWidth();
                        int videoHeight = mp.getVideoHeight();
                        if (videoWidth > 0 && videoHeight > 0) {
                            int availableWidth = Math.max(dp(180),
                                getResources().getDisplayMetrics().widthPixels - dp(64));
                            int targetHeight = Math.round(availableWidth * (videoHeight / (float) videoWidth));
                            targetHeight = Math.max(dp(110), Math.min(dp(230), targetHeight));
                            LinearLayout.LayoutParams videoParams =
                                (LinearLayout.LayoutParams) videoPreview.getLayoutParams();
                            videoParams.height = targetHeight;
                            videoPreview.setLayoutParams(videoParams);
                        }
                        videoPreview.start();
                        setBusy(false, "Prévia carregada. Confira antes de baixar.");
                    });
                    videoPreview.setOnErrorListener((mp, what, extra) -> {
                        setBusy(false, "Não foi possível reproduzir esta prévia. Tente baixar o vídeo diretamente.");
                        return true;
                    });
                    videoPreview.setVideoURI(Uri.parse(mediaUrl));
                });
            } catch (Exception e) {
                handler.post(() -> setBusy(false, e.getMessage()));
            }
        });
    }

    private void iniciarFluxoDownload() {
        String link = linkInput == null ? "" : linkInput.getText().toString().trim();
        if (link.isEmpty()) { setStatus("Cole um link válido primeiro."); return; }
        if (downloadRunning) { setStatus("Já existe um download em andamento."); return; }
        setBusy(true, "Enviando vídeo ao MEDIABOX...");
        network.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("url", link);
                payload.put("plataforma", "auto");
                payload.put("formato", "mp4");
                payload.put("marca_dagua", false);
                payload.put("marca_tipo", "nao");
                payload.put("posicao_marca", "inferior_direito");
                requestJson("POST", "/start", payload);
                downloadRunning = true;
                handler.post(() -> {
                    setBusy(false, "Download iniciado no servidor.");
                    if (progressBar != null) progressBar.setProgress(0);
                    handler.removeCallbacks(pollStatus);
                    handler.post(pollStatus);
                });
            } catch (Exception e) {
                handler.post(() -> setBusy(false,
                    e.getMessage() == null ? "Não foi possível iniciar o download." : e.getMessage()));
            }
        });
    }

    private JSONObject requestJson(String method, String path, JSONObject body) throws Exception {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(BASE_URL + path);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "MEDIABOX-Android/1.0");
            String cookie = CookieManager.getInstance().getCookie(BASE_URL);
            if (cookie != null && !cookie.isEmpty()) connection.setRequestProperty("Cookie", cookie);
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] bytes = body.toString().getBytes("UTF-8");
                try (OutputStream out = connection.getOutputStream()) { out.write(bytes); }
            }
            int code = connection.getResponseCode();
            InputStream stream = code >= 200 && code < 400 ? connection.getInputStream() : connection.getErrorStream();
            StringBuilder raw = new StringBuilder();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, "UTF-8"))) {
                    String line;
                    while ((line = reader.readLine()) != null) raw.append(line);
                }
            }
            JSONObject result = raw.length() == 0 ? new JSONObject() : new JSONObject(raw.toString());
            if (code < 200 || code >= 300) {
                String error = result.optString("erro", "O servidor respondeu HTTP " + code + ".");
                throw new Exception(error);
            }
            return result;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }


    /**
     * TikTok precisa chegar ao armazenamento como MP4 real. Não confia apenas
     * no nome do arquivo: valida HTTP, MIME e a assinatura ISO-BMFF (ftyp).
     */
    private Uri downloadTikTokMp4(String sourceUrl, String requestedName) throws Exception {
        HttpURLConnection connection = null;
        InputStream input = null;
        OutputStream output = null;
        Uri savedUri = null;
        File temporaryFile = null;
        File legacyFinalFile = null;

        try {
            connection = (HttpURLConnection) new URL(sourceUrl).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(120000);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "video/mp4,application/octet-stream;q=0.9,*/*;q=0.1");
            connection.setRequestProperty("User-Agent", "MEDIABOX-Android/1.0");

            String cookie = CookieManager.getInstance().getCookie(BASE_URL);
            if (cookie != null && !cookie.isEmpty()) {
                connection.setRequestProperty("Cookie", cookie);
            }

            int responseCode = connection.getResponseCode();
            if (responseCode != HttpURLConnection.HTTP_OK) {
                throw new java.io.IOException("O servidor não entregou o vídeo (HTTP " + responseCode + "). Nada foi salvo.");
            }

            String mime = connection.getContentType();
            String mimeLower = mime == null ? "" : mime.toLowerCase(java.util.Locale.ROOT);
            if (mimeLower.startsWith("text/")
                    || mimeLower.contains("html")
                    || mimeLower.contains("json")
                    || mimeLower.contains("xml")
                    || (!mimeLower.isEmpty()
                        && !mimeLower.startsWith("video/")
                        && !mimeLower.contains("octet-stream")
                        && !mimeLower.contains("application/mp4"))) {
                throw new java.io.IOException("O servidor devolveu texto ou uma página de erro, não um vídeo MP4. Nada foi salvo.");
            }

            input = new BufferedInputStream(connection.getInputStream());
            byte[] header = new byte[12];
            int headerLength = 0;
            while (headerLength < header.length) {
                int read = input.read(header, headerLength, header.length - headerLength);
                if (read < 0) break;
                headerLength += read;
            }
            if (headerLength < 8 || header[4] != 'f' || header[5] != 't'
                    || header[6] != 'y' || header[7] != 'p') {
                throw new java.io.IOException("O arquivo recebido não é um MP4 válido. O download foi cancelado e nenhum texto foi salvo como vídeo.");
            }

            String safeName = requestedName == null ? "" : requestedName;
            safeName = safeName.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
            safeName = safeName.replaceAll("(?i)\\.[a-z0-9]{2,5}$", "");
            if (safeName.isEmpty()) safeName = "TikTok_video";
            safeName = safeName + "_" + UUID.randomUUID().toString().substring(0, 8) + ".mp4";

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.DISPLAY_NAME, safeName);
                values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/MEDIABOX");
                values.put(MediaStore.Video.Media.IS_PENDING, 1);
                savedUri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
                if (savedUri == null) {
                    throw new java.io.IOException("O Android não conseguiu criar o arquivo na pasta Movies.");
                }
                output = getContentResolver().openOutputStream(savedUri, "w");
            } else {
                File directory = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
                if (directory == null) throw new java.io.IOException("A pasta de vídeos do aplicativo não está disponível.");
                if (!directory.exists() && !directory.mkdirs()) {
                    throw new java.io.IOException("Não foi possível criar a pasta de vídeos.");
                }
                legacyFinalFile = new File(directory, safeName);
                temporaryFile = new File(directory, safeName + ".part");
                output = new FileOutputStream(temporaryFile);
            }

            if (output == null) throw new java.io.IOException("Não foi possível abrir o destino do vídeo.");
            output.write(header, 0, headerLength);
            long totalBytes = headerLength;
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (count == 0) continue;
                output.write(buffer, 0, count);
                totalBytes += count;
            }
            output.flush();
            output.close();
            output = null;
            input.close();
            input = null;

            if (totalBytes < 1024) {
                throw new java.io.IOException("O vídeo recebido está incompleto. Nenhum arquivo foi publicado.");
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues completed = new ContentValues();
                completed.put(MediaStore.Video.Media.IS_PENDING, 0);
                if (getContentResolver().update(savedUri, completed, null, null) <= 0) {
                    throw new java.io.IOException("O Android não conseguiu finalizar o arquivo MP4.");
                }
            } else if (!temporaryFile.renameTo(legacyFinalFile)) {
                throw new java.io.IOException("Não foi possível finalizar o arquivo MP4.");
            }

            return savedUri != null ? savedUri : Uri.fromFile(legacyFinalFile);
        } catch (Exception error) {
            if (savedUri != null) {
                try { getContentResolver().delete(savedUri, null, null); } catch (Exception ignored) { }
            }
            if (temporaryFile != null && temporaryFile.exists()) temporaryFile.delete();
            if (legacyFinalFile != null && legacyFinalFile.exists()) legacyFinalFile.delete();
            throw error;
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) { }
            if (input != null) try { input.close(); } catch (Exception ignored) { }
            if (connection != null) connection.disconnect();
        }
    }

    private void updateDownloadState(JSONObject state) {
        int percent = state.optInt("progresso", 0);
        String message = state.optString("status", "Processando vídeo...");
        if (panelOpen && progressBar != null) {
            progressBar.setProgress(Math.max(0, Math.min(100, percent)));
        }
        if (panelOpen && statusText != null) {
            statusText.setText(message + "  " + percent + "%");
        }
        if (state.optBoolean("ativo", false)) return;
        String error = state.optString("erro", "");
        String downloadUrl = state.optString("download_url", "");
        if (!error.isEmpty()) {
            downloadRunning = false;
            handler.removeCallbacks(pollStatus);
            setBusy(false, error);
            return;
        }
        if (!downloadUrl.isEmpty()) {
            downloadRunning = false;
            handler.removeCallbacks(pollStatus);
            String finalUrl = downloadUrl.startsWith("http") ? downloadUrl : BASE_URL + downloadUrl;
            String filename = state.optString("arquivo", "mediabox_video.mp4");
            if ("tiktok".equalsIgnoreCase(state.optString("plataforma", ""))) {
                setBusy(true, "Validando o vídeo MP4 do TikTok...");
                network.execute(() -> {
                    try {
                        downloadTikTokMp4(finalUrl, filename);
                        handler.post(() -> setBusy(false, "🟢 Vídeo MP4 validado e salvo em Movies/MEDIABOX."));
                    } catch (Exception e) {
                        String downloadError = e.getMessage() == null
                            ? "O TikTok não entregou um vídeo MP4 válido. Nada foi salvo."
                            : e.getMessage();
                        handler.post(() -> setBusy(false, downloadError));
                    }
                });
            } else {
                setBusy(false, "Vídeo pronto. Salvando em Downloads...");
                try {
                    DownloadManager.Request request = new DownloadManager.Request(Uri.parse(finalUrl));
                    request.setTitle(filename);
                    request.setDescription("Download concluído pelo servidor MEDIABOX");
                    request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    request.setAllowedOverMetered(true);
                    request.setAllowedOverRoaming(false);
                    request.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_MOVIES, filename);
                    DownloadManager manager = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                    if (manager == null) throw new IllegalStateException("Gerenciador de downloads indisponível.");
                    manager.enqueue(request);
                    setStatus("Download enviado para a pasta Downloads. 🟢");
                    NotificationManager notifications =
                        (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                    if (notifications != null) {
                        Notification.Builder notice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? new Notification.Builder(this, CHANNEL_ID)
                            : new Notification.Builder(this);
                        notice.setSmallIcon(android.R.drawable.stat_sys_download_done)
                            .setContentTitle("MEDIABOX: vídeo pronto")
                            .setContentText("O arquivo foi enviado para Downloads.")
                            .setAutoCancel(true);
                        notifications.notify(NOTIFICATION_ID, notice.build());
                    }
                } catch (Exception e) {
                    setStatus("Vídeo pronto, mas não foi possível salvar: " + e.getMessage());
                }
            }
        } else {
            downloadRunning = false;
            setBusy(false, message);
        }
    }

    private void setBusy(boolean busy, String message) {
        if (statusText != null) statusText.setText(message);
        if (previewButton != null) previewButton.setEnabled(!busy);
        if (downloadButton != null) downloadButton.setEnabled(!busy && !downloadRunning);
    }

    private void setStatus(String message) {
        if (statusText != null) statusText.setText(message);
    }

    private void closePanel() {
        releaseMusicVisualizer();
        visualizerBarsView = null;
        if (videoPreview != null) {
            videoPreview.stopPlayback();
            videoPreview = null;
        }
        if (panel != null) {
            try { windowManager.removeView(panel); } catch (Exception ignored) { }
            panel = null;
        }
        panelOpen = false;
        linkInput = null; statusText = null; titleText = null;
        progressBar = null; previewButton = null; downloadButton = null;
        playerContent = null; playerHome = null; playerLibraryScreen = null; playerModuleScreen = null;
        playlistContainer = null; musicStatus = null; musicPlayButton = null; musicSearchInput = null;
        lyricsDisplay = null; lyricsScroll = null;
        musicSeekBar = null; musicVolumeBar = null; playbackTimeText = null; userSeeking = false;
        handler.removeCallbacks(playbackProgressTask);
    }

    @Override public void onDestroy() {
        downloadRunning = false;
        handler.removeCallbacks(pollStatus);
        closePanel();
        if (bubble != null) {
            try { windowManager.removeView(bubble); } catch (Exception ignored) { }
            bubble = null;
        }
        persistPlaybackSession();
        handler.removeCallbacks(playbackCheckpoint);
        handler.removeCallbacks(sleepTimerTick);
        if (musicFeatureReceiver != null) {
            try { unregisterReceiver(musicFeatureReceiver); } catch (Exception ignored) { }
            musicFeatureReceiver = null;
        }
        if (audioBecomingNoisyReceiver != null) {
            try { unregisterReceiver(audioBecomingNoisyReceiver); } catch (Exception ignored) { }
            audioBecomingNoisyReceiver = null;
        }
        network.shutdownNow();
        mediaImports.shutdown();
        stopMusicPlayback();
        if (mediaSession != null) {
            try { mediaSession.setActive(false); } catch (Exception ignored) { }
            try { mediaSession.release(); } catch (Exception ignored) { }
            mediaSession = null;
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
