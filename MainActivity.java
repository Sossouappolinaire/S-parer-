package com.stemnotes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_SONG = 1;
    private static final int REQ_STEM = 2;
    private static final int REQ_SAVE = 3;
    private static final int REQ_PERM = 4;
    private static final int REQ_MEDIA = 5;

    private static final int M = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int W = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static final String[] NAV_LABELS = {"Accueil", "Pistes", "Aide", "Profil"};
    private static final int[] NAV_ICONS = {IconView.HOME, IconView.BARS, IconView.HELP, IconView.USER};

    private static final class Stem {
        final String name;
        final File file;
        boolean selected = true;
        boolean poly;
        List<PitchTranscriber.Note> notes;
        volatile String lyrics;
        volatile String lyricsSrc;
        volatile String engine = "";
        volatile boolean lyricsBusy;
        volatile float pct;
        BarView bar;
        TextView pctLabel;
        TextView playLabel;
        TextView mixLabel;

        Stem(String name, File file) {
            this.name = name;
            this.file = file;
        }
    }

    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    // lecture : une ou plusieurs pistes jouées ensemble, synchronisées
    private final LinkedHashMap<Stem, MediaPlayer> mix = new LinkedHashMap<>();
    private boolean mixPaused = false;
    // ralenti de lecture (la hauteur du son ne change pas)
    private float playSpeed = 1f;
    private static final float[] SPEEDS = {0.25f, 0.5f, 0.75f, 1f, 1.25f};
    private float lastGoodSpeed = 1f;
    private boolean speedWarned = false;
    // voix du téléphone qui annonce les notes / accords de la piste choisie
    private static final class VoiceEv {
        final double t; final String text; final boolean bar;
        VoiceEv(double t, String text, boolean bar) { this.t = t; this.text = text; this.bar = bar; }
    }
    private boolean voiceNotes = false;                // la voix dit aussi les notes de la piste (sinon : accords seulement)
    private boolean notesRelative = false;             // noms des notes : vrais noms ou par rapport au Do de la tonalité
    private String explainText = "";                   // fiche écrite de l'explication
    private List<Section> sections = new ArrayList<>();
    private List<int[]> demoSegs = new ArrayList<>(); // la grille à démontrer : {accord, nombre de temps}
    private int demoToken = 0;                         // change quand la démonstration doit s'arrêter
    private short[] clapPcm;
    private double exStart = -1, exEnd = -1;           // intervalle à expliquer, en secondes (-1 = non défini)
    private boolean exActive = false, explainWaiting = false, pendingExplain = false;
    private long exStartedAt = 0;
    // grille d'accords simple : un accord par mesure, uniquement Do, Ré m, Mi m, Fa, Sol, La m
    private static final String[] G_NAMES = {"Do", "Ré m", "Mi m", "Fa", "Sol", "La m"};
    private static final String[] G_SPOKEN = {"Do", "Ré mineur", "Mi mineur", "Fa", "Sol", "La mineur"};
    private static final int[][] G_TONES = {{0, 4, 7}, {2, 5, 9}, {4, 7, 11}, {5, 9, 0}, {7, 11, 2}, {9, 0, 4}};
    private static final class Grid {
        double t0, beat, barDur, bpm;
        int meter, nbeats;
        int tonic;        // note qui joue le rôle du Do (0 = Do ... 6 = Fa dièse ...)
        boolean minor;    // le morceau sonne en mineur : on le lit via son relatif majeur
        int minorTonic;   // tonique du mineur (si minor)
        int[] chord;      // un accord (0..5) par temps, nommé par rapport au Do de la tonalité
    }
    private static final class Section {
        String label;     // Intro, Pause ou Fin
        double t0, t1;
        Stem inst;        // l'instrument qui joue ce passage
    }
    private static final class NoteGroup {
        final double t; final int[] pitches;
        NoteGroup(double t, int[] pitches) { this.t = t; this.pitches = pitches; }
    }
    private Grid grid = null;
    private String gridKey = "";
    private TextView gridLabel;
    private int gridShownBar = -2;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private Stem voiceStem = null;
    private List<VoiceEv> voiceEv = new ArrayList<>();
    private int voiceIdx = 0;
    private double voiceLastSec = -10, voiceLastSaid = -10;
    private int tickCount = 0;
    private static final int[] STEM_COLORS = {0xFFE8590C, 0xFF2F9E44, 0xFF1C7ED6, 0xFFAE3EC9,
            0xFFF59F00, 0xFFD6336C, 0xFF0CA678, 0xFF5C7CFA};

    // vues du lecteur (nulles si non affichées)
    private NoteRollView roll;
    private final List<View> instViews = new ArrayList<>(); // clavier piano / basse du lecteur
    private TextView clockLabel, rollNow, lyPrev, lyCur, lyNext, playAllBtn;
    private SeekBar seek;
    private boolean seeking = false;
    private int lyIdx = -2;
    private ScrollView lyScroll;            // écran chanson : paroles qui défilent comme une vidéo
    private volatile String lyricsQuery = "";      // « Artiste - Titre » saisi à la main pour chercher les paroles
    private volatile String lyricsErr;             // dernière raison d'échec de la recherche de paroles
    private volatile boolean lyricsPdfSaved = false; // dernier PDF de paroles bien enregistré ?
    private TextView lyPlayBtn;             // bouton lecture/pause du panneau de paroles
    private SeekBar lySeek;                 // barre de progression du panneau de paroles
    private TextView lyClock;               // horloge du panneau de paroles
    private TextView lyPlain;               // paroles sans horodatage (défilement proportionnel)
    private final List<TextView> lyViews = new ArrayList<>();
    private String lastNow = "";
    private String lyCacheSrc = null;
    private List<LyricLine> lyCache = new ArrayList<>();

    private static final class LyricLine {
        final double t;
        final String text;
        LyricLine(double t, String text) { this.t = t; this.text = text; }
    }

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (mix.isEmpty()) return;
            tickCount++;
            if (!mixPaused && tickCount % 30 == 0) resync();
            updateLive(false);
            if (!mixPaused) voiceTick(posMs() / 1000.0);
            if (!mixPaused) ui.postDelayed(this, 33);
        }
    };
    private final List<Stem> stems = new ArrayList<>();
    private final Set<String> seenDone = new HashSet<>();
    private final int[] scrollYs = new int[4];
    private final boolean[] helpOpen = new boolean[5];

    private SharedPreferences prefs;
    private FrameLayout content;
    private LinearLayout[] navItems;
    private IconView[] navIcons;
    private TextView[] navLabels;

    private int tab = 0;
    private int renderedTab = -1;
    private int segment = 0; // onglet Pistes : 0 = pistes, 1 = notes

    private Uri songUri;
    private String songName = "";
    private byte[] pendingMidi;
    private boolean savedOnce = false;
    private String stemsTitle = "";          // titre du morceau dont viennent les pistes
    private volatile boolean saving = false;
    private boolean stemsSaved = false;      // les pistes affichées sont déjà dans Separonsta
    private List<StemStore.Song> savedSongs = new ArrayList<>(); // morceaux déjà séparés (Separonsta)
    private Runnable pendingAfterPerm;
    private int importCounter = 0;

    private volatile boolean busy = false;
    private volatile boolean sepRunning = false;
    private volatile boolean anaRunning = false;
    private volatile float sepPct = 0f;      // 0..100
    private volatile float anaPct = 0f;      // 0..1
    private volatile String sepStatus = "";
    private volatile String anaStatus = "";

    // vues « vivantes » mises à jour pendant les tâches (nulles si l'écran n'est pas affiché)
    private BarView homeSepBar, homeAnaBar, progressBar;
    private TextView homeSepText, homeAnaText, progressLabel, extractLabel;
    private ArtView homeArt1, homeArt2;

    // ============================================================ cycle de vie
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.init(this);
        prefs = getSharedPreferences("stemnotes", MODE_PRIVATE);

        getWindow().setStatusBarColor(Ui.CREAM);
        getWindow().setNavigationBarColor(Ui.WHITE);
        int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);

        LinearLayout root = vbox();
        root.setBackgroundColor(Ui.CREAM);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(M, 0, 1f));
        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        root.addView(line, new LinearLayout.LayoutParams(M, Ui.dp(1)));
        root.addView(buildNav(), new LinearLayout.LayoutParams(M, W));
        setContentView(root);

        render(false);
        // clé MVSEP enregistrée automatiquement après l'installation (une seule fois : vous pouvez la changer dans Profil)
        if (!prefs.getBoolean("default_token_set", false)) {
            prefs.edit().putString("token", SupabaseConfig.DEFAULT_MVSEP_TOKEN).putBoolean("default_token_set", true).apply();
        }
        loadTokenFromSupabase();
        ui.postDelayed(new Runnable() { @Override public void run() { resumePending(); } }, 2000);
        requestMediaAccess();
    }

    /** Accès à la musique (retrouver les morceaux de Separonsta) et aux notifications (suivi en arrière-plan). */
    private void requestMediaAccess() {
        if (Build.VERSION.SDK_INT < 23) return;
        int asked = prefs.getInt("media_asked", 0);
        if (asked >= 3) return; // refusé plusieurs fois : on n'insiste plus
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.READ_MEDIA_AUDIO") != android.content.pm.PackageManager.PERMISSION_GRANTED)
                need.add("android.permission.READ_MEDIA_AUDIO");
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
                need.add("android.permission.POST_NOTIFICATIONS");
        } else {
            if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                need.add(android.Manifest.permission.READ_EXTERNAL_STORAGE);
            if (Build.VERSION.SDK_INT < 29
                    && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                need.add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (need.isEmpty()) return;
        prefs.edit().putInt("media_asked", asked + 1).apply();
        requestPermissions(need.toArray(new String[0]), REQ_MEDIA);
    }

    // ------------------------------------------------------------ travail en arrière-plan
    /** Démarre la notification « en cours » : Android n'arrête plus l'appli quand on la quitte. */
    private android.os.PowerManager.WakeLock wakeLock;

    private void keepAlive(String text) {
        try {
            if (wakeLock == null) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(android.content.Context.POWER_SERVICE);
                if (pm != null) wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "stemnotes:work");
            }
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(3 * 60 * 60 * 1000L);
        } catch (Throwable ignored) {
        }
        try {
            Intent i = new Intent(this, WorkService.class);
            i.putExtra("text", text);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Throwable ignored) {
        }
    }

    /** Arrête la notification quand plus aucune tâche ne tourne. */
    private void releaseKeepAlive() {
        // léger délai : l'analyse automatique qui suit une séparation démarre avant, et garde alors la notification
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (busy) return; // une autre tâche vient de démarrer (analyse après séparation)
                try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Throwable ignored) { }
                try { stopService(new Intent(MainActivity.this, WorkService.class)); } catch (Throwable ignored) { }
            }
        }, 3000);
    }

    /** Récupère la clé MVSEP dans Supabase au lancement et l'enregistre. */
    private void loadTokenFromSupabase() {
        exec.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    // la clé intégrée prime ; la clé en ligne ne sert que si aucune clé n'est enregistrée
                    if (prefs.getString("token", "").trim().isEmpty()) {
                        final String t = SupabaseConfig.fetchMvsepToken();
                        if (!t.isEmpty()) {
                            prefs.edit().putString("token", t).apply();
                            ui.post(new Runnable() {
                                @Override
                                public void run() {
                                    render(false);
                                }
                            });
                        }
                    }
                } catch (Exception ignored) {
                    // hors ligne : on garde la clé déjà enregistrée
                }
                try {
                    final String g = SupabaseConfig.fetchGroqToken();
                    if (!g.isEmpty() && !g.equals(prefs.getString("groq_token", ""))) {
                        prefs.edit().putString("groq_token", g).apply();
                    }
                } catch (Exception ignored) {
                    // pas de clé Groq en ligne : on utilise celle du Profil
                }
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopPlayback();
        if (tts != null) { try { tts.shutdown(); } catch (Exception ignored) { } tts = null; }
        if (busy) exec.shutdown(); else exec.shutdownNow(); // une tâche en cours va jusqu'au bout
    }

    @Override
    protected void onPause() {
        super.onPause();
        pauseAll();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSavedSongs();
    }

    /** Relit la liste des morceaux déjà séparés (en arrière-plan) et réaffiche l'accueil si elle a changé. */
    private void refreshSavedSongs() {
        exec.execute(new Runnable() {
            @Override public void run() {
                final List<StemStore.Song> now = StemStore.listSongs(getApplicationContext());
                boolean same = now.size() == savedSongs.size();
                for (int i = 0; same && i < now.size(); i++) {
                    same = now.get(i).title.equals(savedSongs.get(i).title) && now.get(i).count == savedSongs.get(i).count
                            && now.get(i).analyzed == savedSongs.get(i).analyzed;
                }
                if (same) return;
                ui.post(new Runnable() {
                    @Override public void run() {
                        savedSongs = now;
                        if ((tab == 0 || (tab == 1 && segment == 0)) && mix.isEmpty() && !sepRunning && !anaRunning) {
                            render(false);
                        }
                    }
                });
            }
        });
    }

    // ============================================================ nouvelle séparation
    private boolean hasUnsavedStems() {
        if (stemsSaved) return false;
        for (Stem x : stems) if (!x.name.equals("Morceau complet")) return true;
        return false;
    }

    /** Repart de zéro : on peut choisir un nouveau morceau à séparer. */
    private void newSeparation() {
        if (busy || sepRunning || anaRunning) { toast("Une tâche est en cours"); return; }
        if (hasUnsavedStems()) {
            new AlertDialog.Builder(this)
                    .setTitle("Nouvelle séparation")
                    .setMessage("Les pistes actuelles (et leurs notes) ne sont pas enregistrées dans Separonsta. "
                            + "Les retirer de l'écran quand même ?\n\nAstuce : « Télécharger les pistes » les garde "
                            + "dans la liste des morceaux déjà séparés.")
                    .setPositiveButton("Continuer", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int w) { resetForNewSeparation(); }
                    })
                    .setNegativeButton("Annuler", null)
                    .show();
        } else {
            resetForNewSeparation();
        }
    }

    private void resetForNewSeparation() {
        stopPlayback();
        stems.clear();
        seenDone.clear();
        songUri = null;
        songName = "";
        stemsTitle = "";
        savedOnce = false;
        stemsSaved = false;
        pendingMidi = null;
        segment = 0;
        tab = 0;
        render(true);
        pickAudio(REQ_SONG);
    }

    /** Charge un morceau déjà séparé (dossier Separonsta) : analyse, notes, MIDI… sans nouvelle séparation. */
    private void openSavedSong(final String title) {
        if (busy) { toast("Une tâche est en cours"); return; }
        if (hasUnsavedStems()) {
            new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage("Les pistes affichées ne sont pas enregistrées dans Separonsta. Les remplacer par ce morceau ?")
                    .setPositiveButton("Remplacer", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int w) { loadSavedSong(title); }
                    })
                    .setNegativeButton("Annuler", null)
                    .show();
        } else {
            loadSavedSong(title);
        }
    }

    private void loadSavedSong(final String title) {
        if (busy) { toast("Une tâche est en cours"); return; }
        busy = true;
        sepRunning = true;
        sepPct = 5f;
        sepStatus = "Chargement de " + title;
        render(false);
        keepAlive("Chargement de " + title);
        exec.execute(new Runnable() {
            @Override public void run() {
                try {
                    List<Stem> found = readSavedStems(title);
                    if (found.isEmpty()) throw new Exception("aucune piste trouvée pour " + title);
                    sepPct = 100f; sepStatus = "Terminé"; sepRunning = false;
                    finishSeparation(found, title, "Morceau chargé : " + title, true);
                } catch (Throwable e) {
                    sepRunning = false;
                    toastLater("Erreur : " + e.getMessage());
                    ui.post(new Runnable() {
                        @Override public void run() { render(false); }
                    });
                } finally {
                    sepRunning = false;
                    busy = false;
                    releaseKeepAlive();
                }
            }
        });
    }

    /** Relit les pistes enregistrées d'un morceau vers le cache de l'app. */
    private List<Stem> readSavedStems(String title) throws Exception {
        List<StemStore.Entry> saved = StemStore.list(getApplicationContext(), title);
        List<Stem> found = new ArrayList<>();
        for (int i = 0; i < saved.size(); i++) {
            StemStore.Entry e = saved.get(i);
            File f = new File(getCacheDir(), "stem_" + i);
            StemStore.copyTo(getApplicationContext(), e.uri, f);
            Stem st = new Stem(e.instrument, f);
            st.poly = guessPoly(e.instrument);
            String low = e.instrument.toLowerCase(Locale.ROOT);
            st.selected = defaultSelected(low);
            NoteStore.Loaded ld = NoteStore.load(getApplicationContext(), title, e.instrument);
            if (ld != null) { // analyse déjà faite : notes et paroles relues sans internet
                st.notes = ld.notes;
                st.engine = ld.engine;
                st.lyrics = ld.lyrics;
                if (ld.notes != null) st.pct = 1f;
            }
            found.add(st);
            sepPct = 10f + 90f * (i + 1) / saved.size();
            postLive();
        }
        return found;
    }

    /** Carte « Morceaux déjà séparés » : un appui charge le morceau. */
    private View savedSongsCard() {
        LinearLayout card = vbox();
        card.setBackground(Ui.box(Ui.WHITE, 18, Ui.YELLOW_BORDER, 1.5f));
        card.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(8));
        card.addView(Ui.text(this, "Morceaux déjà séparés · hors ligne", 16, Ui.INK, true));
        card.addView(Ui.text(this, "Séparations et analyses sont enregistrées automatiquement. Touchez un morceau pour le rouvrir sans internet.", 11, Ui.MUTED, false),
                Ui.lp(M, W, 0, 3, 0, 6));
        for (final StemStore.Song so : savedSongs) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
            LinearLayout t = vbox();
            t.addView(Ui.text(this, so.title, 14, Ui.INK, true));
            boolean current = !stems.isEmpty() && !stemsTitle.isEmpty() && so.title.equals(StemStore.safe(stemsTitle));
            t.addView(Ui.text(this, so.count + " piste(s)" + (so.analyzed ? " · analysé ✓" : " · pas encore analysé") + (current ? " · affiché" : ""), 11, Ui.MUTED, false),
                    Ui.lp(W, W, 0, 2, 0, 0));
            row.addView(t, new LinearLayout.LayoutParams(0, W, 1f));
            row.addView(new IconView(this, IconView.ARROW, Ui.INK), new LinearLayout.LayoutParams(Ui.dp(18), Ui.dp(18)));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openSavedSong(so.title); }
            });
            Ui.pressable(row);
            card.addView(row, new LinearLayout.LayoutParams(M, W));
        }
        return card;
    }

    // ============================================================ lecture (une piste seule ou plusieurs ensemble)
    private static String fmtTime(int ms) {
        int sec = Math.max(0, ms / 1000);
        return String.format(Locale.US, "%d:%02d", sec / 60, sec % 60);
    }

    private static boolean isPlayingSafe(MediaPlayer p) {
        try { return p.isPlaying(); } catch (Exception e) { return false; }
    }

    private int posMs() {
        int m = 0;
        for (MediaPlayer p : mix.values()) {
            try { m = Math.max(m, p.getCurrentPosition()); } catch (Exception ignored) { }
        }
        return m;
    }

    private int durMs() {
        int m = 0;
        for (MediaPlayer p : mix.values()) {
            try { m = Math.max(m, p.getDuration()); } catch (Exception ignored) { }
        }
        return m;
    }

    private String playText(Stem s) {
        if (mix.size() == 1 && mix.containsKey(s)) {
            String t = fmtTime(posMs()) + " / " + fmtTime(durMs());
            return (mixPaused ? "▶ Reprendre · " : "⏸ Pause · ") + t;
        }
        return "▶ Écouter seul";
    }

    private String mixText(Stem s) {
        return mix.containsKey(s) ? "✓ Dans le mix (retirer)" : "+ Jouer avec le mix";
    }

    private void stopPlayback() {
        ui.removeCallbacks(ticker);
        for (MediaPlayer p : mix.values()) {
            try { p.stop(); } catch (Exception ignored) { }
            try { p.release(); } catch (Exception ignored) { }
        }
        mix.clear();
        mixPaused = false;
        exActive = false;
        explainWaiting = false;
        demoToken++;
        stopVoice();
    }

    private void pauseAll() {
        if (mix.isEmpty()) return;
        for (MediaPlayer p : mix.values()) {
            try { if (p.isPlaying()) p.pause(); } catch (Exception ignored) { }
        }
        mixPaused = true;
        ui.removeCallbacks(ticker);
        stopVoice();
    }

    private void resumeAll() {
        for (MediaPlayer p : mix.values()) {
            try { p.start(); applySpeed(p); } catch (Exception ignored) { }
        }
        mixPaused = false;
        voiceLastSec = -10;
        ui.removeCallbacks(ticker);
        ui.post(ticker);
    }

    /** Remet d'aplomb les pistes qui dérivent légèrement les unes par rapport aux autres. */
    private void resync() {
        MediaPlayer ref = null;
        for (MediaPlayer p : mix.values()) {
            if (isPlayingSafe(p)) { ref = p; break; }
        }
        if (ref == null) return;
        try {
            int rp = ref.getCurrentPosition();
            for (MediaPlayer p : mix.values()) {
                if (p == ref || !isPlayingSafe(p)) continue;
                if (Math.abs(p.getCurrentPosition() - rp) > 120) p.seekTo(rp);
            }
        } catch (Exception ignored) {
        }
    }

    private void seekAll(int ms) {
        voiceLastSec = -10;
        for (MediaPlayer p : mix.values()) {
            try { p.seekTo(Math.min(ms, p.getDuration())); } catch (Exception ignored) { }
        }
    }

    /** Ajoute une piste à la lecture, calée sur la position actuelle des autres. */
    private boolean addPlayer(final Stem s, int atMs) {
        if (s.file == null || !s.file.exists()) { toast("Fichier audio introuvable"); return false; }
        MediaPlayer mp = new MediaPlayer();
        try {
            FileInputStream fis = new FileInputStream(s.file);
            try {
                mp.setDataSource(fis.getFD());
            } finally {
                fis.close();
            }
            mp.prepare();
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer m) {
                    for (MediaPlayer o : mix.values()) {
                        if (o != m && isPlayingSafe(o)) return; // une autre piste continue
                    }
                    stopPlayback();
                    render(false);
                }
            });
            mix.put(s, mp);
            if (atMs > 0) {
                final MediaPlayer fmp = mp;
                mp.setOnSeekCompleteListener(new MediaPlayer.OnSeekCompleteListener() {
                    @Override public void onSeekComplete(MediaPlayer m) {
                        m.setOnSeekCompleteListener(null);
                        if (!mixPaused && mix.containsValue(fmp)) {
                            try { m.start(); applySpeed(m); } catch (Exception ignored) { }
                        }
                    }
                });
                mp.seekTo(Math.min(atMs, mp.getDuration()));
            } else if (!mixPaused) {
                mp.start();
                applySpeed(mp);
            }
            return true;
        } catch (Exception e) {
            mix.remove(s);
            try { mp.release(); } catch (Exception ignored) { }
            toast("Lecture impossible : " + e.getMessage());
            return false;
        }
    }

    /** « Écouter seul » : joue uniquement cette piste (ou met en pause / reprend si elle joue déjà seule). */
    private void togglePlay(final Stem s) {
        if (mix.size() == 1 && mix.containsKey(s)) {
            if (mixPaused) resumeAll(); else pauseAll();
            render(false);
            return;
        }
        stopPlayback();
        addPlayer(s, 0);
        render(false);
        ui.post(ticker);
    }

    /** Ajoute ou retire une piste du mix en cours : les pistes jouent ensemble, au même endroit. */
    private void toggleMix(Stem s) {
        if (mix.containsKey(s)) {
            MediaPlayer p = mix.remove(s);
            try { p.stop(); } catch (Exception ignored) { }
            try { p.release(); } catch (Exception ignored) { }
            if (mix.isEmpty()) stopPlayback();
        } else if (mix.isEmpty()) {
            mixPaused = false;
            addPlayer(s, 0);
        } else {
            addPlayer(s, posMs());
        }
        render(false);
        ui.removeCallbacks(ticker);
        if (!mix.isEmpty() && !mixPaused) ui.post(ticker);
    }

    private void togglePauseAll() {
        if (mix.isEmpty()) return;
        if (mixPaused) resumeAll(); else pauseAll();
        render(false);
    }

    // ------------------------------------------------------------ ralenti
    private void applySpeed(MediaPlayer p) {
        try {
            p.setPlaybackParams(new PlaybackParams().setSpeed(playSpeed).setPitch(1f));
            lastGoodSpeed = playSpeed;
        } catch (Exception e) {
            if (playSpeed < 1f && playSpeed != lastGoodSpeed) {
                // vitesse refusée par l'appareil : retour à la dernière vitesse qui marchait
                if (!speedWarned) {
                    speedWarned = true;
                    toast("Cet appareil ne ralentit pas jusqu'à " + Math.round(playSpeed * 100) + " %");
                }
                playSpeed = lastGoodSpeed;
                try { p.setPlaybackParams(new PlaybackParams().setSpeed(playSpeed).setPitch(1f)); } catch (Exception ignored) { }
            }
        }
    }

    /** Change la vitesse sans reconstruire l'écran (utilisé pendant que le curseur glisse). */
    private void setSpeedLive(float f) {
        playSpeed = Math.max(0.1f, Math.min(1.5f, f));
        speedWarned = false;
        for (MediaPlayer p : mix.values()) {
            if (isPlayingSafe(p)) applySpeed(p); // les pistes en pause l'appliquent à la reprise
        }
    }

    private void setSpeed(float f) {
        setSpeedLive(f);
        render(false);
    }

    private static String speedLabel(float f) {
        String t = (f == Math.floor(f)) ? String.valueOf((int) f) : String.valueOf(f).replace('.', ',');
        return t + "×";
    }

    // ------------------------------------------------------------ voix qui annonce les notes
    private static final String GOOGLE_TTS = "com.google.android.tts";

    private boolean googleTtsInstalled() {
        try { getPackageManager().getPackageInfo(GOOGLE_TTS, 0); return true; } catch (Exception e) { return false; }
    }

    private void openGoogleTtsStore() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + GOOGLE_TTS)));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + GOOGLE_TTS)));
            } catch (Exception ignored) { }
        }
    }

    /** Voix automatique (celle du téléphone) ou voix Google ; si Google manque, ouvre sa page d'installation. */
    private void setTtsEngine(String e) {
        prefs.edit().putString("tts_engine", e).apply();
        if (tts != null) { try { tts.shutdown(); } catch (Exception ignored) { } tts = null; }
        ttsReady = false;
        if ("google".equals(e) && !googleTtsInstalled()) {
            toast("La voix Google n'est pas installée : installez « Synthèse vocale Google », puis revenez");
            openGoogleTtsStore();
        } else if (voiceStem != null) {
            initTts();
        }
        render(false);
    }

    private void initTts() {
        if (tts != null) return;
        boolean wantGoogle = "google".equals(prefs.getString("tts_engine", "auto"));
        String engine = (wantGoogle && googleTtsInstalled()) ? GOOGLE_TTS : null;
        ttsReady = false;
        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    pendingExplain = false;
                    toast("Voix du téléphone indisponible");
                    return;
                }
                int r = tts.setLanguage(Locale.FRENCH);
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    toast("Voix française à installer : téléchargez-la dans l'écran qui s'ouvre");
                    try { startActivity(new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)); } catch (Exception ignored) { }
                }
                tts.setSpeechRate(0.95f);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onDone(String id) {
                        if (id != null && !"note".equals(id)) {
                            final String fid = id;
                            ui.post(new Runnable() { @Override public void run() { onSpeechDone(fid); } });
                        }
                    }
                    @Override public void onError(String id) {
                        if (id != null && !"note".equals(id)) {
                            final String fid = id;
                            ui.post(new Runnable() { @Override public void run() { onSpeechDone(fid); } });
                        }
                    }
                });
                ttsReady = true;
                if (pendingExplain) {
                    pendingExplain = false;
                    ui.post(new Runnable() { @Override public void run() { explainStart(); } });
                }
            }
        }, engine);
    }

    private void stopVoice() {
        if (tts != null && ttsReady) { try { tts.stop(); } catch (Exception ignored) { } }
    }

    private void sayNote(String text) {
        if (tts == null || !ttsReady) return;
        try { tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "note"); } catch (Exception ignored) { }
    }

    /** Choisit la piste à expliquer. La voix ne parle que lorsqu'on touche « Expliquer l'intervalle ». */
    private void setVoice(Stem s) {
        voiceStem = (s == voiceStem) ? null : s;
        if (voiceStem != null) initTts();
        voiceLastSec = -10;
        render(false);
    }

    private void setVoiceNotes(boolean on) {
        voiceNotes = on;
        voiceLastSec = -10;
        render(false);
    }

    // ------------------------------------------------------------ intervalle à expliquer
    private static final String[] DEG_FR = {"Do", "Do dièse", "Ré", "Ré dièse", "Mi", "Fa", "Fa dièse", "Sol", "Sol dièse", "La", "La dièse", "Si"};
    private static final String[] KEY_MAJOR_FR = {"Do", "Ré bémol", "Ré", "Mi bémol", "Mi", "Fa", "Fa dièse", "Sol", "La bémol", "La", "Si bémol", "Si"};
    private static final String[] KEY_MINOR_FR = {"Do", "Do dièse", "Ré", "Ré dièse", "Mi", "Fa", "Fa dièse", "Sol", "Sol dièse", "La", "Si bémol", "Si"};
    private static final String[] NUM_FR = {"zéro", "une", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf", "dix"};
    private static final double[] KS_MAJ = {6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88};
    private static final double[] KS_MIN = {6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17};

    private double beatTime(int k) { return grid.t0 + k * grid.beat; }

    private String noteName(int pitch) {
        int pc = ((pitch % 12) + 12) % 12;
        if (notesRelative && grid != null) pc = (pc - grid.tonic + 12) % 12;
        return DEG_FR[pc];
    }

    private static String spokenTime(double sec) {
        int t = (int) Math.round(sec);
        int m = t / 60, r = t % 60;
        if (m == 0) return r + " secondes";
        return m + (m > 1 ? " minutes" : " minute") + (r == 0 ? "" : " " + r);
    }

    /** Durée en temps (un temps = une noire) dite avec les valeurs de notes. */
    private static String valueWord(int n) {
        switch (n) {
            case 1: return "une noire";
            case 2: return "une blanche";
            case 3: return "une blanche pointée";
            case 4: return "une ronde";
            default: break;
        }
        int q = n / 4, r = n % 4;
        String a = q == 1 ? "une ronde" : (q <= 10 ? NUM_FR[q] : String.valueOf(q)) + " rondes";
        return r == 0 ? a : a + " plus " + valueWord(r);
    }

    private static String valueShort(int n) {
        switch (n) {
            case 1: return "noire";
            case 2: return "blanche";
            case 3: return "blanche pointée";
            case 4: return "ronde";
            default: return n % 4 == 0 ? (n / 4) + " rondes" : n + " temps";
        }
    }

    private void explainStart() {
        if (mix.isEmpty()) return;
        if (exStart < 0 || exEnd <= exStart) { toast("Définissez le début, puis la fin de l'intervalle"); return; }
        if (voiceStem == null) {
            Stem pick = null;
            for (Stem x : stems) {
                if (x.notes == null || isDrums(x)) continue;
                if (pick == null || x.name.toLowerCase(Locale.ROOT).contains("piano")) pick = x;
            }
            if (pick == null) { toast("Analysez d'abord les notes d'une piste"); return; }
            voiceStem = pick;
        }
        initTts();
        if (!ttsReady) { pendingExplain = true; toast("Préparation de la voix…"); return; }
        demoToken++;
        ensureGrid();
        String intro = prepareExplain();
        if (intro.length() > 3800) intro = intro.substring(0, 3800);
        exActive = true;
        pauseAll();
        seekAll((int) (exStart * 1000));
        voiceLastSec = -10;
        explainWaiting = true;
        render(false);
        int r = TextToSpeech.ERROR;
        try { r = tts.speak(intro, TextToSpeech.QUEUE_FLUSH, null, "intro"); } catch (Exception ignored) { }
        if (r != TextToSpeech.SUCCESS) startDemo();
        else ui.postDelayed(new Runnable() { @Override public void run() { startExplainPlayback(); } }, 300000);
    }

    // ------------------------------------------------------------ démonstration : on tape les temps et on lit la grille
    private void speakStage(String text, String id) {
        int r = TextToSpeech.ERROR;
        try { r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id); } catch (Exception ignored) { }
        if (r != TextToSpeech.SUCCESS) onSpeechDone(id);
    }

    /** Étapes du cours, enchaînées quand la voix a fini de parler. */
    private void onSpeechDone(String id) {
        if (!exActive || !explainWaiting) return;
        if ("intro".equals(id)) startDemo();
        else if ("demoA".equals(id)) runClapPass(1);
        else if ("demoB".equals(id)) runClapPass(2);
        else if ("demoC".equals(id)) startExplainPlayback();
    }

    private void startDemo() {
        if (!exActive || !explainWaiting) return;
        if (demoSegs.isEmpty() || grid == null) { startExplainPlayback(); return; }
        speakStage("Je vous montre la grille. Je tape un coup de main sur chaque temps, et je dis l'accord au moment où il change. Regardez bien.", "demoA");
    }

    /** Un coup de main par temps ; l'accord est dit au premier temps. Tour 1 : les accords. Tour 2 : les accords avec leur durée. */
    private void runClapPass(final int pass) {
        if (!exActive || !explainWaiting || grid == null) return;
        final int token = demoToken;
        long beatMs = (long) (Math.max(0.55, grid.beat / Math.max(0.1f, playSpeed)) * 1000);
        long t = 500;
        for (final int[] sg : demoSegs) {
            for (int j = 0; j < sg[1]; j++) {
                final boolean first = j == 0;
                final String txt = pass == 1 ? G_SPOKEN[sg[0]] : G_SPOKEN[sg[0]] + ", " + valueWord(sg[1]);
                ui.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (token != demoToken || !exActive || !explainWaiting) return;
                        clap();
                        if (first) sayNote(txt);
                    }
                }, t);
                t += beatMs;
            }
        }
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (token != demoToken || !exActive || !explainWaiting) return;
                if (pass == 1) speakStage("On recommence. Tapez avec moi, et lisez la grille avec moi.", "demoB");
                else speakStage("Très bien ! Maintenant, écoutez la grille dans le morceau.", "demoC");
            }
        }, t + 300);
    }

    /** Petit bruit de main : un souffle très court généré ici, sans fichier son. */
    private void clap() {
        try {
            final int sr = 22050;
            if (clapPcm == null) {
                int n = sr / 10;
                short[] pcm = new short[n];
                java.util.Random rnd = new java.util.Random(7);
                for (int i = 0; i < n; i++) {
                    double env = Math.exp(-i / (sr * 0.015));
                    pcm[i] = (short) ((rnd.nextDouble() * 2 - 1) * env * 28000);
                }
                clapPcm = pcm;
            }
            final android.media.AudioTrack tr = new android.media.AudioTrack(android.media.AudioManager.STREAM_MUSIC, sr,
                    android.media.AudioFormat.CHANNEL_OUT_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT,
                    clapPcm.length * 2, android.media.AudioTrack.MODE_STATIC);
            tr.write(clapPcm, 0, clapPcm.length);
            tr.play();
            ui.postDelayed(new Runnable() {
                @Override public void run() { try { tr.release(); } catch (Exception ignored) { } }
            }, 400);
        } catch (Exception ignored) { }
    }

    /** Lance la lecture de l'intervalle une fois l'introduction dite. */
    private void startExplainPlayback() {
        if (!explainWaiting || !exActive || mix.isEmpty()) return;
        explainWaiting = false;
        exStartedAt = System.currentTimeMillis();
        resumeAll();
        render(false);
    }

    private void clearInterval() {
        exStart = -1; exEnd = -1; exActive = false; explainWaiting = false; pendingExplain = false; demoToken++;
        explainText = "";
        voiceEv = new ArrayList<>();
        voiceLastSec = -10;
        stopVoice();
        render(false);
    }

    /** Appelée à chaque image : dit la mesure, l'accord ou la note qui vient d'arriver. */
    private void voiceTick(double sec) {
        if (exActive && !explainWaiting && exEnd > 0 && sec >= exEnd
                && System.currentTimeMillis() - exStartedAt > 800) {
            exActive = false;
            pauseAll();
            sayNote("Voilà, c'est la fin de l'extrait.");
            render(false);
            return;
        }
        if (!exActive || explainWaiting) return; // sans demande d'explication : lecture normale, la voix ne dit rien
        if (voiceEv.isEmpty()) return;
        if (exStart >= 0 && exEnd > exStart && (sec < exStart - 0.05 || sec > exEnd)) {
            voiceLastSec = -10; // hors de l'intervalle : la voix se tait
            return;
        }
        if (sec < voiceLastSec - 0.3 || sec > voiceLastSec + 1.0) {
            // saut dans le morceau (curseur, reprise) : on se replace sans parler
            int i = 0;
            while (i < voiceEv.size() && voiceEv.get(i).t <= sec - 0.05) i++;
            voiceIdx = i;
            voiceLastSaid = -10;
        } else {
            VoiceEv last = null, prio = null;
            while (voiceIdx < voiceEv.size() && voiceEv.get(voiceIdx).t <= sec) {
                VoiceEv e = voiceEv.get(voiceIdx++);
                last = e;
                if (e.bar) prio = e;
            }
            VoiceEv say = prio != null ? prio : last;
            if (say != null && (say.bar || say.t - voiceLastSaid >= 0.3)) { // pas de coupure sur les passages très rapides
                voiceLastSaid = say.t;
                sayNote(say.text);
            }
        }
        voiceLastSec = sec;
    }

    // ------------------------------------------------------------ notes
    /** Petit ensemble trié de hauteurs, sans doublons. */
    private static final class TreeSetInts {
        private final java.util.TreeSet<Integer> set = new java.util.TreeSet<>();
        void add(int v) { set.add(v); }
        int[] toArray() {
            int[] r = new int[set.size()];
            int k = 0;
            for (int v : set) r[k++] = v;
            return r;
        }
    }

    /** Notes qui démarrent dans [a, b[, regroupées quand elles sont presque simultanées. */
    private List<NoteGroup> noteGroups(List<PitchTranscriber.Note> src, double a, double b) {
        List<NoteGroup> out = new ArrayList<>();
        if (src == null) return out;
        List<PitchTranscriber.Note> all = new ArrayList<>();
        for (PitchTranscriber.Note n : src) if (n.start >= a && n.start < b) all.add(n);
        Collections.sort(all, new java.util.Comparator<PitchTranscriber.Note>() {
            @Override public int compare(PitchTranscriber.Note x, PitchTranscriber.Note y) {
                return Double.compare(x.start, y.start);
            }
        });
        int i = 0;
        while (i < all.size()) {
            int j = i + 1;
            while (j < all.size() && all.get(j).start - all.get(i).start <= 0.06) j++;
            TreeSetInts ps = new TreeSetInts();
            for (int k = i; k < j; k++) ps.add(all.get(k).pitch);
            out.add(new NoteGroup(all.get(i).start, ps.toArray()));
            i = j;
        }
        return out;
    }

    /** Uniquement des noms de notes, jamais d'accord. */
    private String voiceText(int[] ps, boolean piano) {
        int n = ps.length;
        if (n == 1) {
            return (piano ? (ps[0] >= 60 ? "main droite " : "main gauche ") : "") + noteName(ps[0]);
        }
        if (piano && n == 2 && ps[1] - ps[0] >= 5 && ps[0] <= 67 && ps[1] >= 53) {
            return "main gauche " + noteName(ps[0]) + ", main droite " + noteName(ps[1]);
        }
        StringBuilder sb = new StringBuilder();
        if (piano) sb.append(ps[n - 1] < 60 ? "main gauche " : (ps[0] >= 60 ? "main droite " : "deux mains "));
        int max = Math.min(n, 4); // au-delà de 4 notes, la voix ne cite que les 4 premières
        for (int k = 0; k < max; k++) {
            if (k > 0) sb.append(" et ");
            sb.append(noteName(ps[k]));
        }
        return sb.toString();
    }

    private String groupCard(NoteGroup g) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < g.pitches.length; k++) {
            if (k > 0) sb.append('+');
            sb.append(noteName(g.pitches[k]).replace(" dièse", "♯"));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ intro, pauses
    private Stem pickInstrument(double a, double b, Stem vocal) {
        Stem best = null;
        int bestN = 2; // au moins 3 notes pour parler d'un instrument qui joue
        for (Stem x : stems) {
            if (x == vocal || x.notes == null || isDrums(x)) continue;
            int n = 0;
            for (PitchTranscriber.Note nt : x.notes) if (nt.start >= a && nt.start < b) n++;
            if (n > bestN) { bestN = n; best = x; }
        }
        return best;
    }

    /**
     * Intro : de la première note jouée jusqu'à l'entrée du chant, par l'instrument qui commence en premier.
     * Pause : quand le chant s'arrête, par l'instrument qui joue pendant ce temps (Fin : après le dernier chant).
     */
    private List<Section> findSections(double durSec) {
        List<Section> out = new ArrayList<>();
        Stem vocal = null;
        for (Stem x : stems) {
            String ln = x.name.toLowerCase(Locale.ROOT);
            if (x.notes != null && (ln.contains("chant") || ln.contains("voix") || ln.contains("vocal"))) { vocal = x; break; }
        }
        if (vocal == null) return out;
        List<PitchTranscriber.Note> vn = new ArrayList<>();
        for (PitchTranscriber.Note n : vocal.notes) if (n.end - n.start >= 0.15) vn.add(n);
        if (vn.isEmpty()) return out;
        Collections.sort(vn, new java.util.Comparator<PitchTranscriber.Note>() {
            @Override public int compare(PitchTranscriber.Note x, PitchTranscriber.Note y) {
                return Double.compare(x.start, y.start);
            }
        });
        double firstVoc = vn.get(0).start;
        Stem first = null;
        double firstT = 1e9;
        for (Stem x : stems) {
            if (x == vocal || x.notes == null || isDrums(x)) continue;
            for (PitchTranscriber.Note n : x.notes) if (n.start < firstT) { firstT = n.start; first = x; }
        }
        if (first != null && firstVoc - firstT >= 2.0) {
            Section sc = new Section();
            sc.label = "Intro"; sc.t0 = firstT; sc.t1 = firstVoc; sc.inst = first;
            out.add(sc);
        }
        double prevEnd = vn.get(0).end;
        for (int i = 1; i < vn.size(); i++) {
            PitchTranscriber.Note n = vn.get(i);
            if (n.start - prevEnd >= 4.0) {
                Stem inst = pickInstrument(prevEnd, n.start, vocal);
                if (inst != null) {
                    Section sc = new Section();
                    sc.label = "Pause"; sc.t0 = prevEnd; sc.t1 = n.start; sc.inst = inst;
                    out.add(sc);
                }
            }
            prevEnd = Math.max(prevEnd, n.end);
        }
        if (durSec - prevEnd >= 4.0) {
            Stem inst = pickInstrument(prevEnd, durSec, vocal);
            if (inst != null) {
                Section sc = new Section();
                sc.label = "Fin"; sc.t0 = prevEnd; sc.t1 = durSec; sc.inst = inst;
                out.add(sc);
            }
        }
        return out;
    }

    // ------------------------------------------------------------ préparation du cours
    /** Prépare ce que la voix va dire, les annonces pendant la lecture et la fiche écrite. Renvoie l'introduction parlée. */
    private String prepareExplain() {
        double dur = durMs() / 1000.0;
        sections = findSections(dur);
        demoSegs = new ArrayList<>();
        List<VoiceEv> chordEv = new ArrayList<>();
        List<VoiceEv> otherEv = new ArrayList<>();
        StringBuilder say = new StringBuilder();
        StringBuilder card = new StringBuilder();
        say.append("Bonjour ! Nous allons étudier l'extrait qui va de ").append(spokenTime(exStart))
                .append(" à ").append(spokenTime(exEnd)).append(", soit ").append(Math.round(exEnd - exStart)).append(" secondes. ");
        card.append("Extrait ").append(fmtTime((int) (exStart * 1000))).append(" → ").append(fmtTime((int) (exEnd * 1000)));

        if (grid == null) {
            say.append("Je n'ai pas réussi à déterminer clairement la mesure et la grille d'accords de ce morceau. ");
            card.append("\nGrille d'accords : non trouvée");
        } else {
            int m = grid.meter;
            String doName = KEY_MAJOR_FR[grid.tonic];
            if (grid.minor) {
                say.append("Première chose, la tonalité : ").append(KEY_MINOR_FR[grid.minorTonic]).append(" mineur. On la lit comme ")
                        .append(doName).append(" majeur, qui a exactement les mêmes notes. ");
                card.append("\nTonalité : ").append(KEY_MINOR_FR[grid.minorTonic]).append(" mineur (lu comme ").append(doName).append(" majeur)");
            } else {
                say.append("Première chose, la tonalité : ").append(doName).append(" majeur. ");
                card.append("\nTonalité : ").append(doName).append(" majeur");
            }
            if (grid.tonic != 0) {
                say.append("Ici, ").append(doName).append(" est notre Do : je nomme tous les accords par rapport à lui. ");
                card.append("  → ").append(doName).append(" = Do");
            } else {
                say.append("Ici, pas de décalage : Do est bien Do. ");
            }
            say.append("La mesure est à ").append(m).append(" temps, le tempo est d'environ ").append(Math.round(grid.bpm))
                    .append(" battements par minute, et un temps vaut une noire. ");
            card.append("\n").append(m).append(" temps · environ ").append(Math.round(grid.bpm)).append(" bpm · 1 temps = 1 noire");

            // temps chantés de l'extrait (hors intro et pauses)
            boolean[] sung = new boolean[grid.nbeats];
            for (int k = 0; k < grid.nbeats; k++) {
                double tc = beatTime(k) + grid.beat / 2;
                boolean in = false;
                for (Section sc : sections) if (tc >= sc.t0 && tc < sc.t1) { in = true; break; }
                sung[k] = !in;
            }
            int bw0 = Math.max(0, (int) Math.ceil((exStart - grid.t0) / grid.beat - 1e-6));
            int bw1 = Math.min(grid.nbeats - 1, (int) Math.floor((exEnd - grid.t0) / grid.beat + 1e-6) - 1);
            int o = -1;
            for (int k = bw0; k <= bw1; k++) if (sung[k] && k % m == 0) { o = k; break; }

            int[] eff = new int[grid.nbeats];
            for (int k = 0; k < grid.nbeats; k++) eff[k] = grid.chord[k];
            int[] cons = null;
            List<int[]> segs = new ArrayList<>();
            int runStart = -1, runBars = 0, cyc = 1, L = m;
            if (o >= 0 && bw1 - o + 1 >= m) {
                // taille du cycle : 1, 2, 4 ou 8 mesures, la plus courte qui se répète bien
                int[] cand = {1, 2, 4, 8};
                int chosen = -1, fallback = -1;
                double fbR = -1;
                for (int P : cand) {
                    int LL = P * m;
                    if (o + LL > bw1) break;
                    int cnt = 0, eq = 0;
                    for (int k = o; k + LL <= bw1; k++) {
                        if (sung[k] && sung[k + LL]) { cnt++; if (grid.chord[k] == grid.chord[k + LL]) eq++; }
                    }
                    if (cnt < m) continue;
                    double r = (double) eq / cnt;
                    if (r > fbR) { fbR = r; fallback = P; }
                    if (chosen < 0 && r >= 0.8) chosen = P;
                }
                if (chosen < 0) chosen = fallback;
                if (chosen < 0) chosen = Math.max(1, Math.min(4, (bw1 - o + 1) / m));
                cyc = chosen;
                L = chosen * m;
                cons = new int[L];
                for (int pos = 0; pos < L; pos++) {
                    int[] votes = new int[6];
                    for (int k = o + pos; k <= bw1; k += L) if (sung[k]) votes[grid.chord[k]]++;
                    int bi = 0;
                    for (int c = 1; c < 6; c++) if (votes[c] > votes[bi]) bi = c;
                    cons[pos] = bi;
                }
                for (int pos = 0; pos < L; pos++) {
                    if (!segs.isEmpty() && segs.get(segs.size() - 1)[0] == cons[pos]) segs.get(segs.size() - 1)[1]++;
                    else segs.add(new int[]{cons[pos], 1});
                }
                // durée pendant laquelle la grille fonctionne : la plus longue suite de mesures qui la suivent
                int curStart = -1, curLen = 0;
                for (int b = 0; o + (b + 1) * m - 1 <= bw1; b++) {
                    int k0 = o + b * m, good = 0;
                    boolean allSung = true;
                    for (int i = 0; i < m; i++) {
                        int k = k0 + i;
                        if (!sung[k]) allSung = false;
                        else if (grid.chord[k] == cons[(k - o) % L]) good++;
                    }
                    if (allSung && good >= Math.max(1, m - 1)) {
                        if (curLen == 0) curStart = k0;
                        curLen++;
                        if (curLen > runBars) { runBars = curLen; runStart = curStart; }
                    } else {
                        curLen = 0;
                    }
                }
                if (runStart >= 0) {
                    for (int k = runStart; k < runStart + runBars * m && k < grid.nbeats; k++) eff[k] = cons[(k - o) % L];
                }

                demoSegs = segs;
                say.append("Voici la grille d'accords. ");
                card.append("\nGrille : ");
                for (int i = 0; i < segs.size(); i++) {
                    int c = segs.get(i)[0], n = segs.get(i)[1];
                    if (i > 0) { say.append("Puis "); card.append(" │ "); }
                    say.append(G_SPOKEN[c]).append(", ").append(valueWord(n)).append(", soit ").append(n).append(" temps. ");
                    card.append(G_NAMES[c]).append(' ').append(valueShort(n));
                }
                if (runBars >= 2 * cyc) {
                    say.append("Ensuite, on reprend la grille depuis le début. ");
                    card.append("  ↻");
                }
                if (runBars > 0) {
                    double ta = beatTime(runStart), tb = beatTime(runStart + runBars * m);
                    say.append("Cette grille fonctionne pendant ").append(runBars).append(runBars > 1 ? " mesures" : " mesure")
                            .append(", de ").append(spokenTime(ta)).append(" à ").append(spokenTime(tb));
                    card.append("\nValable : ").append(runBars).append(runBars > 1 ? " mesures" : " mesure")
                            .append(", de ").append(fmtTime((int) (ta * 1000))).append(" à ").append(fmtTime((int) (tb * 1000)));
                    if (runBars >= 2 * cyc) {
                        say.append(". Elle tourne ").append(runBars / cyc).append(" fois");
                        card.append(" (").append(runBars / cyc).append(" fois)");
                    }
                    say.append(". ");
                } else {
                    say.append("Attention, dans cet extrait la grille change souvent : ne la prenez que comme un guide. ");
                    card.append("\nValable : grille approximative");
                }
            }

            // annonces d'accords pendant la lecture
            for (int k = bw0; k <= bw1; k++) {
                if (!sung[k]) continue;
                int c = eff[k];
                boolean restart = cons != null && runStart >= 0 && k > runStart && k < runStart + runBars * m && (k - o) % L == 0;
                boolean segStart = k == bw0 || !sung[k - 1] || eff[k - 1] != c;
                if (!(restart || segStart)) continue;
                int bar = k / m + 1;
                String txt = restart ? "On reprend. Mesure " + bar + ", " + G_SPOKEN[c]
                        : (k % m == 0 ? "Mesure " + bar + ", " + G_SPOKEN[c] : "puis " + G_SPOKEN[c]);
                chordEv.add(new VoiceEv(Math.max(0, beatTime(k)), txt, true));
            }
        }

        // intro et pauses : uniquement les notes, jamais d'accord
        boolean anySec = false;
        for (Section sc : sections) {
            if (sc.t1 <= exStart || sc.t0 >= exEnd) continue;
            anySec = true;
            String nm = sc.inst.name;
            boolean piano = nm.toLowerCase(Locale.ROOT).contains("piano");
            String what;
            if ("Intro".equals(sc.label)) {
                say.append("Au début, il y a l'intro : c'est la piste ").append(nm).append(" qui joue en premier. ");
                what = "Intro, jouée par la piste " + nm + ". Voici ses notes.";
            } else if ("Pause".equals(sc.label)) {
                say.append("Quand le chant s'arrête, c'est la piste ").append(nm).append(" qui joue la pause. ");
                what = "La pause, jouée par la piste " + nm + ". Voici ses notes.";
            } else {
                say.append("À la fin, après le chant, c'est la piste ").append(nm).append(" qui joue. ");
                what = "La fin, jouée par la piste " + nm + ". Voici ses notes.";
            }
            otherEv.add(new VoiceEv(Math.max(0, sc.t0), what, true));
            List<NoteGroup> gs = noteGroups(notesOf(sc.inst), sc.t0, sc.t1);
            StringBuilder line = new StringBuilder(sc.label + " " + fmtTime((int) (sc.t0 * 1000)) + "-" + fmtTime((int) (sc.t1 * 1000)) + " · " + nm + " : ");
            for (int i = 0; i < gs.size(); i++) {
                NoteGroup g = gs.get(i);
                otherEv.add(new VoiceEv(g.t, voiceText(g.pitches, piano), false));
                if (i < 14) { if (i > 0) line.append(' '); line.append(groupCard(g)); }
            }
            if (gs.size() > 14) line.append(" …");
            if (gs.isEmpty()) line.append("(pas de notes détectées)");
            card.append("\n").append(line);
            if ("Intro".equals(sc.label)) otherEv.add(new VoiceEv(sc.t1, "Et le chant arrive.", true));
            else if ("Pause".equals(sc.label)) otherEv.add(new VoiceEv(sc.t1, "Et le chant reprend.", true));
        }
        if (anySec) say.append("Dans ces passages, je ne donne que les notes, sans accords. ");

        // notes de la piste choisie dans les parties chantées (si demandé)
        if (voiceNotes && voiceStem != null && !isDrums(voiceStem)) {
            boolean piano = voiceStem.name.toLowerCase(Locale.ROOT).contains("piano");
            for (NoteGroup g : noteGroups(notesOf(voiceStem), exStart, exEnd)) {
                boolean skip = false;
                for (Section sc : sections) if (g.t >= sc.t0 && g.t < sc.t1) { skip = true; break; }
                if (!skip) for (VoiceEv c : chordEv) if (Math.abs(c.t - g.t) <= 0.15) { skip = true; break; }
                if (!skip) otherEv.add(new VoiceEv(g.t, voiceText(g.pitches, piano), false));
            }
        }
        say.append(demoSegs.isEmpty() ? "Écoutez bien." : "Pour finir, je vais vous montrer la grille en tapant les temps avec la main.");

        List<VoiceEv> all = new ArrayList<>(chordEv);
        all.addAll(otherEv);
        Collections.sort(all, new java.util.Comparator<VoiceEv>() {
            @Override public int compare(VoiceEv a, VoiceEv b) { return Double.compare(a.t, b.t); }
        });
        voiceEv = all;
        explainText = card.toString();
        return say.toString();
    }

    // ------------------------------------------------------------ analyse du morceau
    /** Recalcule l'analyse si les pistes ou les notes ont changé. */
    private void ensureGrid() {
        double dur = durMs() / 1000.0;
        StringBuilder k = new StringBuilder();
        k.append((int) dur).append(prefs.getBoolean("snap_key", false));
        for (Stem x : stems) if (x.notes != null) k.append('|').append(x.notes.size());
        String key = k.toString();
        if (key.equals(gridKey)) return;
        gridKey = key;
        grid = dur > 6 ? analyzeGrid(dur) : null;
    }

    private static double corr(double[] x, double[] prof, int tonic) {
        double mx = 0, my = 0;
        for (int i = 0; i < 12; i++) { mx += x[i]; my += prof[i]; }
        mx /= 12; my /= 12;
        double sxy = 0, sxx = 0, syy = 0;
        for (int pc = 0; pc < 12; pc++) {
            double a = x[pc] - mx, b = prof[(pc - tonic + 12) % 12] - my;
            sxy += a * b; sxx += a * a; syy += b * b;
        }
        return sxy / Math.sqrt(sxx * syy + 1e-9);
    }

    /**
     * Cherche le tempo, le nombre de temps par mesure (2, 3 ou 4), la tonalité, puis un accord par temps
     * choisi parmi six accords simples (Do, Ré m, Mi m, Fa, Sol, La m) nommés par rapport au Do de la tonalité.
     * Les changements d'accord tombent de préférence sur les temps forts.
     */
    private Grid analyzeGrid(double durSec) {
        int bins = (int) (durSec * 100) + 10;
        if (bins < 600) return null;
        float[] a = new float[bins];
        int cnt = 0;
        for (Stem x : stems) {
            if (x.notes == null) continue;
            boolean dr = isDrums(x);
            for (PitchTranscriber.Note n : x.notes) {
                int b = (int) (n.start * 100);
                if (b < 1 || b >= bins - 1) continue;
                float w = (float) (0.4 + 0.6 * n.velocity / 127.0);
                if (!dr && n.pitch < 52) w *= 1.5f;
                a[b] += w; a[b - 1] += 0.5f * w; a[b + 1] += 0.5f * w;
                cnt++;
            }
        }
        if (cnt < 24) return null;

        // tempo (entre 60 et 180 battements par minute), avec une préférence pour ~110
        int bestLag = 50;
        double bestSc = -1;
        for (int lag = 33; lag <= 100; lag++) {
            double r = 0;
            for (int i = 0; i + lag < bins; i++) r += a[i] * a[i + lag];
            r /= (bins - lag);
            double lg = Math.log((6000.0 / lag) / 110.0) / Math.log(2) / 0.6;
            double sc = r * Math.exp(-0.5 * lg * lg);
            if (sc > bestSc) { bestSc = sc; bestLag = lag; }
        }
        // affinage : période et départ qui collent le mieux aux attaques sur tout le morceau
        double bestP = bestLag, bestComb = -1;
        int bestPh = 0;
        for (int st = -15; st <= 15; st++) {
            double pf = bestLag * (1 + st * 0.002);
            int maxPh = (int) pf;
            for (int ph = 0; ph < maxPh; ph++) {
                double sum = 0;
                int k = 0;
                for (double pos = ph; pos < bins - 1; pos += pf) { sum += a[(int) Math.round(pos)]; k++; }
                double m = sum / Math.max(1, k);
                if (m > bestComb) { bestComb = m; bestP = pf; bestPh = ph; }
            }
        }
        int nb = (int) ((bins - 2 - bestPh) / bestP);
        if (nb < 4) return null;
        double[] strength = new double[nb];
        for (int k = 0; k < nb; k++) strength[k] = a[(int) Math.round(bestPh + k * bestP)];

        // nombre de temps par mesure : le groupe où le premier temps ressort le plus
        int bestM = 4, bestJ = 0;
        double bestScore = -1;
        for (int m = 2; m <= 4; m++) {
            double[] sum = new double[m];
            int[] c = new int[m];
            for (int k = 0; k < nb; k++) { sum[k % m] += strength[k]; c[k % m]++; }
            double tot = 0;
            for (double v : sum) tot += v;
            double mean = tot / nb;
            int jm = 0;
            double mx = -1;
            for (int j = 0; j < m; j++) {
                double av = sum[j] / Math.max(1, c[j]);
                if (av > mx) { mx = av; jm = j; }
            }
            double others = (tot - sum[jm]) / Math.max(1, nb - c[jm]);
            double score = (mx - others) / (mean + 1e-6);
            score *= (m == 4 ? 1.15 : (m == 2 ? 0.9 : 1.0)); // 4 temps est le cas le plus courant
            if (score > bestScore) { bestScore = score; bestM = m; bestJ = jm; }
        }

        double beat = bestP / 100.0;
        double barDur = bestM * beat;
        double t0 = (bestPh + bestJ * bestP) / 100.0;
        t0 -= Math.floor((t0 + 0.3 * barDur) / barDur) * barDur;
        int nbeats = (int) Math.ceil((durSec - t0) / beat);
        if (nbeats < 8) return null;

        // notes présentes à chaque temps (et sur tout le morceau, pour la tonalité)
        double[][] chroma = new double[nbeats][12];
        double[] total = new double[12];
        for (Stem x : stems) {
            if (isDrums(x)) continue;
            List<PitchTranscriber.Note> ns = notesOf(x);
            if (ns == null) continue;
            String ln = x.name.toLowerCase(Locale.ROOT);
            double sw = isBass(x) ? 1.4 : ((ln.contains("chant") || ln.contains("voix") || ln.contains("vocal")) ? 0.5 : 1.0);
            for (PitchTranscriber.Note n : ns) {
                int b0 = (int) Math.floor((n.start - t0) / beat);
                int b1 = (int) Math.floor((n.end - t0) / beat);
                for (int b = Math.max(0, b0); b <= Math.min(nbeats - 1, b1); b++) {
                    double ts = t0 + b * beat, te = ts + beat;
                    double ov = Math.min(n.end, te) - Math.max(n.start, ts);
                    if (ov <= 0) continue;
                    double w = ov * (0.4 + 0.6 * n.velocity / 127.0) * sw;
                    if (n.pitch < 55) w *= 1.6; // les graves donnent la fondamentale de l'accord
                    int pc = ((n.pitch % 12) + 12) % 12;
                    chroma[b][pc] += w;
                    total[pc] += w;
                }
            }
        }
        double sumT = 0;
        for (double v : total) sumT += v;
        if (sumT < 1e-6) return null;

        // tonalité : la note qui joue le rôle du Do (un morceau mineur est lu via son relatif majeur)
        double bestK = -2;
        int kTonic = 0;
        boolean kMinor = false;
        for (int t = 0; t < 12; t++) {
            double cM = corr(total, KS_MAJ, t), cm = corr(total, KS_MIN, t);
            if (cM > bestK) { bestK = cM; kTonic = t; kMinor = false; }
            if (cm > bestK) { bestK = cm; kTonic = t; kMinor = true; }
        }
        int tonic = kMinor ? (kTonic + 3) % 12 : kTonic;

        // accord de chaque temps, par rapport au Do : Viterbi (peu de changements, de préférence sur les temps forts)
        double[][] em = new double[nbeats][6];
        for (int b = 0; b < nbeats; b++) {
            double[] cv = new double[12];
            double tot = 0;
            for (int pc = 0; pc < 12; pc++) {
                cv[pc] = chroma[b][pc] + 0.25 * ((b > 0 ? chroma[b - 1][pc] : 0) + (b + 1 < nbeats ? chroma[b + 1][pc] : 0));
                tot += cv[pc];
            }
            if (tot < 1e-6) continue; // silence : aucun accord ne l'emporte
            for (int c = 0; c < 6; c++) {
                double sSum = 0, inSum = 0;
                for (int t = 0; t < 3; t++) {
                    double v = cv[(tonic + G_TONES[c][t]) % 12];
                    sSum += (t == 0 ? 1.2 : 1.0) * v;
                    inSum += v;
                }
                em[b][c] = (sSum - 0.35 * (tot - inSum)) / tot;
            }
        }
        double[][] dp = new double[nbeats][6];
        int[][] bp = new int[nbeats][6];
        for (int c = 0; c < 6; c++) { dp[0][c] = em[0][c]; bp[0][c] = c; }
        for (int b = 1; b < nbeats; b++) {
            int pos = b % bestM;
            boolean strong = pos == 0 || (bestM == 4 && pos == 2);
            double pen = strong ? 0.25 : 0.7;
            for (int c = 0; c < 6; c++) {
                double best = dp[b - 1][c];
                int arg = c;
                for (int c2 = 0; c2 < 6; c2++) {
                    if (c2 == c) continue;
                    double v = dp[b - 1][c2] - pen;
                    if (v > best) { best = v; arg = c2; }
                }
                dp[b][c] = best + em[b][c];
                bp[b][c] = arg;
            }
        }
        int[] chord = new int[nbeats];
        int cur = 0;
        double bb = -1e18;
        for (int c = 0; c < 6; c++) if (dp[nbeats - 1][c] > bb) { bb = dp[nbeats - 1][c]; cur = c; }
        for (int b = nbeats - 1; b >= 0; b--) { chord[b] = cur; cur = bp[b][cur]; }

        Grid g = new Grid();
        g.t0 = t0; g.beat = beat; g.barDur = barDur; g.bpm = 60.0 / beat; g.meter = bestM; g.nbeats = nbeats;
        g.tonic = tonic; g.minor = kMinor; g.minorTonic = kTonic; g.chord = chord;
        return g;
    }

    // ------------------------------------------------------------ puces de réglage du lecteur
    private TextView optChip(String text, boolean on, View.OnClickListener l) {
        TextView t = Ui.text(this, text, 12, on ? Ui.WHITE : Ui.INK, true);
        t.setBackground(Ui.box(on ? Ui.ORANGE : Ui.TRACK, 14, 0, 0));
        t.setPadding(Ui.dp(12), Ui.dp(6), Ui.dp(12), Ui.dp(6));
        t.setOnClickListener(l);
        Ui.pressable(t);
        return t;
    }

    private void addChipRow(LinearLayout card, String label, List<TextView> chips) {
        card.addView(Ui.text(this, label, 12, Ui.MUTED, true), Ui.lp(M, W, 0, 10, 0, 4));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (TextView c : chips) row.addView(c, Ui.lp(W, W, 0, 0, 6, 0));
        hs.addView(row);
        card.addView(hs, new LinearLayout.LayoutParams(M, W));
    }

    /** Ralenti + pistes jouées ensemble + voix + intervalle à expliquer. */
    private void buildPlayerOptions(LinearLayout card) {
        // 1. vitesse
        List<TextView> sp = new ArrayList<>();
        for (final float f : SPEEDS) {
            sp.add(optChip(speedLabel(f), Math.abs(playSpeed - f) < 0.01f, new View.OnClickListener() {
                @Override public void onClick(View v) { setSpeed(f); }
            }));
        }
        addChipRow(card, "🐢 Vitesse de lecture (de 10 % à 150 %)", sp);
        final TextView speedLbl = Ui.text(this, "Réglage fin : " + Math.round(playSpeed * 100) + " %", 12, Ui.INK, true);
        card.addView(speedLbl, Ui.lp(M, W, 0, 8, 0, 0));
        SeekBar speedBar = new SeekBar(this);
        speedBar.setMax(140); // 10 % .. 150 %
        speedBar.setProgress(Math.max(0, Math.min(140, Math.round(playSpeed * 100) - 10)));
        speedBar.setProgressTintList(ColorStateList.valueOf(Ui.ORANGE));
        speedBar.setThumbTintList(ColorStateList.valueOf(Ui.ORANGE));
        speedBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                setSpeedLive((progress + 10) / 100f);
                speedLbl.setText("Réglage fin : " + Math.round(playSpeed * 100) + " %");
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { render(false); }
        });
        card.addView(speedBar, new LinearLayout.LayoutParams(M, W));

        // 2. pistes jouées ensemble : on ajoute ou on retire à volonté
        List<TextView> mx = new ArrayList<>();
        for (final Stem x : stems) {
            if (x.file == null || !x.file.exists()) continue;
            mx.add(optChip((mix.containsKey(x) ? "✓ " : "+ ") + x.name, mix.containsKey(x), new View.OnClickListener() {
                @Override public void onClick(View v) { toggleMix(x); }
            }));
        }
        if (mx.size() > 1) addChipRow(card, "🎚 Jouer ensemble (touchez pour ajouter ou retirer)", mx);

        // 3. voix du téléphone
        List<TextView> vc = new ArrayList<>();
        vc.add(optChip("Auto (piano)", voiceStem == null, new View.OnClickListener() {
            @Override public void onClick(View v) { setVoice(null); }
        }));
        for (final Stem x : stems) {
            if (x.notes == null || isDrums(x)) continue;
            vc.add(optChip("🔊 " + x.name, x == voiceStem, new View.OnClickListener() {
                @Override public void onClick(View v) { setVoice(x); }
            }));
        }
        if (vc.size() <= 1) return;
        addChipRow(card, "🗣 Piste à expliquer (la voix ne parle que si vous touchez « Expliquer »)", vc);

        boolean google = "google".equals(prefs.getString("tts_engine", "auto"));
        List<TextView> en = new ArrayList<>();
        en.add(optChip("Voix automatique", !google, new View.OnClickListener() {
            @Override public void onClick(View v) { setTtsEngine("auto"); }
        }));
        en.add(optChip("Voix Google", google, new View.OnClickListener() {
            @Override public void onClick(View v) { setTtsEngine("google"); }
        }));
        addChipRow(card, "🔈 Moteur de la voix", en);

        List<TextView> ct = new ArrayList<>();
        ct.add(optChip("Accords + notes de la piste", voiceNotes, new View.OnClickListener() {
            @Override public void onClick(View v) { setVoiceNotes(true); }
        }));
        ct.add(optChip("Accords seulement", !voiceNotes, new View.OnClickListener() {
            @Override public void onClick(View v) { setVoiceNotes(false); }
        }));
        addChipRow(card, "Ce que dit la voix (hors intro et pauses)", ct);

        List<TextView> nn = new ArrayList<>();
        nn.add(optChip("Vrais noms (Fa dièse…)", !notesRelative, new View.OnClickListener() {
            @Override public void onClick(View v) { notesRelative = false; render(false); }
        }));
        nn.add(optChip("Par rapport au Do de la tonalité", notesRelative, new View.OnClickListener() {
            @Override public void onClick(View v) { notesRelative = true; render(false); }
        }));
        addChipRow(card, "Noms des notes (intro, pauses)", nn);

        // 4. intervalle à expliquer
        List<TextView> iv = new ArrayList<>();
        iv.add(optChip("📍 Début " + (exStart >= 0 ? fmtTime((int) (exStart * 1000)) : "—"), exStart >= 0, new View.OnClickListener() {
            @Override public void onClick(View v) {
                exStart = posMs() / 1000.0;
                if (exEnd <= exStart) exEnd = -1;
                exActive = false;
                explainText = "";
                voiceLastSec = -10;
                render(false);
            }
        }));
        iv.add(optChip("🏁 Fin " + (exEnd > 0 ? fmtTime((int) (exEnd * 1000)) : "—"), exEnd > 0, new View.OnClickListener() {
            @Override public void onClick(View v) {
                double t = posMs() / 1000.0;
                if (exStart < 0 || t <= exStart + 1) { toast("Placez d'abord le début, puis avancez (20 s ou plus) avant de toucher Fin"); return; }
                exEnd = t;
                explainText = "";
                voiceLastSec = -10;
                render(false);
            }
        }));
        iv.add(optChip("▶ Expliquer l'intervalle", exActive, new View.OnClickListener() {
            @Override public void onClick(View v) { explainStart(); }
        }));
        iv.add(optChip("✕ Effacer", false, new View.OnClickListener() {
            @Override public void onClick(View v) { clearInterval(); }
        }));
        String len = (exStart >= 0 && exEnd > exStart) ? " · durée " + fmtTime((int) ((exEnd - exStart) * 1000)) : "";
        addChipRow(card, "📍 Intervalle à expliquer : avancez le curseur, touchez Début, puis Fin" + len, iv);
    }

    // ------------------------------------------------------------ paroles synchronisées
    private List<LyricLine> lyricLines() {
        Stem src = null;
        for (Stem x : stems) {
            if (x.lyrics != null && mix.containsKey(x)) { src = x; break; }
        }
        if (src == null) {
            for (Stem x : stems) if (x.lyrics != null) { src = x; break; }
        }
        if (src == null) return new ArrayList<>();
        if (src.lyrics.equals(lyCacheSrc)) return lyCache;
        List<LyricLine> out = new ArrayList<>();
        Pattern pat = Pattern.compile("^(\\d+):(\\d{1,2}(?:\\.\\d+)?)\\s+(.*)$");
        for (String line : src.lyrics.split("\n")) {
            Matcher m = pat.matcher(line.trim());
            if (m.matches()) {
                double t = Integer.parseInt(m.group(1)) * 60 + Double.parseDouble(m.group(2));
                out.add(new LyricLine(t, m.group(3)));
            }
        }
        lyCacheSrc = src.lyrics;
        lyCache = out;
        return out;
    }

    private static final int LY_DIM = 0x88FFFFFF;

    /** Écran chanson : met en avant la ligne en cours et fait défiler les paroles au rythme de la lecture. */
    private void updateLyricScroll(double sec, boolean force) {
        if (lyScroll == null) return;
        if (!lyViews.isEmpty()) {
            List<LyricLine> lines = lyricLines();
            int idx = -1;
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).t <= sec + 0.15) idx = i; else break;
            }
            if (!force && idx == lyIdx) return;
            lyIdx = idx;
            for (int i = 0; i < lyViews.size(); i++) {
                lyViews.get(i).setTextColor(i == idx ? Ui.WHITE : LY_DIM);
            }
            if (idx >= 0 && idx < lyViews.size()) {
                final TextView cur = lyViews.get(idx);
                lyScroll.post(new Runnable() {
                    @Override public void run() {
                        if (lyScroll == null) return;
                        int target = cur.getTop() + cur.getHeight() / 2 - lyScroll.getHeight() / 2;
                        lyScroll.smoothScrollTo(0, Math.max(0, target));
                    }
                });
            }
        } else if (lyPlain != null && (force || tickCount % 3 == 0)) {
            int dur = durMs();
            if (dur <= 0 || lyScroll.getChildCount() == 0) return;
            int range = lyScroll.getChildAt(0).getHeight() - lyScroll.getHeight();
            if (range > 0) lyScroll.scrollTo(0, (int) ((double) range * Math.min(1.0, sec * 1000.0 / dur)));
        }
    }

    private void updateLyrics(double sec, boolean force) {
        if (lyScroll != null) { updateLyricScroll(sec, force); return; }
        if (lyCur == null) return;
        List<LyricLine> lines = lyricLines();
        int idx = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).t <= sec + 0.15) idx = i; else break;
        }
        if (!force && idx == lyIdx) return;
        lyIdx = idx;
        lyPrev.setText(idx >= 1 ? lines.get(idx - 1).text : "");
        lyCur.setText(idx >= 0 ? lines.get(idx).text : "♪");
        lyNext.setText(idx + 1 < lines.size() ? lines.get(idx + 1).text : "");
    }

    /** Met à jour les vues du lecteur (défilé, horloge, paroles, boutons). */
    private void updateLive(boolean force) {
        if (mix.isEmpty()) return;
        int pos = posMs();
        double sec = pos / 1000.0;
        if (roll != null) {
            roll.setTime(sec);
            if (rollNow != null && (force || tickCount % 3 == 0)) {
                String now = roll.soundingAt(sec);
                if (!now.equals(lastNow)) {
                    lastNow = now;
                    rollNow.setText(now.isEmpty() ? "…" : now);
                }
            }
        }
        for (View v : instViews) {
            if (v instanceof PianoView) ((PianoView) v).setTime(sec);
            else if (v instanceof BassView) ((BassView) v).setTime(sec);
            else if (v instanceof DrumView) ((DrumView) v).setTime(sec);
            else if (v instanceof ToubaView) ((ToubaView) v).setTime(sec);
        }
        if (force || tickCount % 15 == 0) {
            if (clockLabel != null) clockLabel.setText(fmtTime(pos) + " / " + fmtTime(durMs()));
            if (seek != null && !seeking) seek.setProgress(pos);
            if (lyClock != null) lyClock.setText(fmtTime(pos) + " / " + fmtTime(durMs()));
            if (lySeek != null && !seeking) lySeek.setProgress(pos);
            for (Stem x : stems) {
                if (x.playLabel != null) x.playLabel.setText(playText(x));
            }
        }
        updateLyrics(sec, force);
    }

    /** Tonalité unique du morceau, calculée sur toutes les pistes mélodiques ensemble. */
    private String songKey() {
        List<List<PitchTranscriber.Note>> all = new ArrayList<>();
        for (Stem x : stems) {
            if (x.notes != null && !isDrums(x)) all.add(x.notes);
        }
        return PitchTranscriber.detectKeyMulti(all);
    }

    private static boolean isDrums(Stem x) {
        String n = x.name.toLowerCase(Locale.ROOT);
        return n.contains("batterie") || n.contains("drum");
    }

    private static boolean isBass(Stem x) {
        String n = x.name.toLowerCase(Locale.ROOT);
        return n.contains("basse") || n.contains("bass");
    }

    /** Pistes cochées par défaut : toutes, sauf « Instrumental » (mélange de tout, il ferait doublon avec les autres pistes). */
    private static boolean defaultSelected(String low) {
        return !low.trim().startsWith("instrum");
    }

    /** Notes d'une piste, calées sur la tonalité du morceau si l'option est activée. */
    private List<PitchTranscriber.Note> notesOf(Stem x) {
        if (x.notes == null) return null;
        if (prefs.getBoolean("snap_key", false) && !isDrums(x)) {
            return PitchTranscriber.snapToKey(x.notes, songKey());
        }
        return x.notes;
    }

    /** Carte « Lecteur » : défilé des notes + paroles + commandes, pour les pistes en lecture. */
    private void buildPlayer(LinearLayout col) {
        if (mix.isEmpty()) {
            boolean any = anyNotes();
            for (Stem x : stems) if (x.lyrics != null) any = true;
            if (any) {
                col.addView(Ui.text(this, "Lancez une piste (▶) pour voir les notes et les paroles défiler.",
                        12, Ui.MUTED, false), Ui.lp(M, W, 0, 0, 0, 12));
            }
            return;
        }
        LinearLayout card = vbox();
        card.setBackground(Ui.box(Ui.WHITE, 18, Ui.ORANGE, 2));
        card.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Ui.text(this, "Lecteur", 16, Ui.INK, true), new LinearLayout.LayoutParams(0, W, 1f));
        String key = songKey();
        if (!key.equals("indéterminée")) top.addView(pill("Tonalité : " + key, Ui.YELLOW_SOFT, Ui.INK));
        card.addView(top);

        StringBuilder names = new StringBuilder();
        for (Stem x : mix.keySet()) {
            if (names.length() > 0) names.append("  +  ");
            names.append(x.name);
        }
        card.addView(Ui.text(this, "En lecture : " + names, 12, Ui.MUTED, false), Ui.lp(M, W, 0, 3, 0, 4));
        buildPlayerOptions(card);
        if (exStart >= 0 && exEnd > exStart && explainText.length() > 0) {
            gridLabel = Ui.text(this, explainText, 12, Ui.INK, false);
            gridLabel.setTypeface(Typeface.MONOSPACE);
            gridLabel.setBackground(Ui.box(Ui.CREAM, 12, 0, 0));
            gridLabel.setPadding(Ui.dp(10), Ui.dp(8), Ui.dp(10), Ui.dp(8));
            gridShownBar = -2;
            card.addView(gridLabel, Ui.lp(M, W, 0, 10, 0, 0));
        }
        card.addView(new View(this), new LinearLayout.LayoutParams(M, Ui.dp(8)));

        // défilé des notes
        List<NoteRollView.Track> tracks = new ArrayList<>();     // défilé des notes (sans la batterie)
        List<NoteRollView.Track> instTracks = new ArrayList<>(); // instruments animés (avec la batterie)
        for (Stem x : mix.keySet()) {
            List<PitchTranscriber.Note> n = notesOf(x);
            if (n != null) {
                int colr = STEM_COLORS[stems.indexOf(x) % STEM_COLORS.length];
                if (isDrums(x)) {
                    // la batterie et le Touba sont deux instruments distincts
                    instTracks.add(new NoteRollView.Track(x.name, colr, DrumTranscriber.kitOnly(n)));
                    instTracks.add(new NoteRollView.Track("Touba", colr, DrumTranscriber.toubaOnly(n)));
                } else {
                    NoteRollView.Track t = new NoteRollView.Track(x.name, colr, n);
                    instTracks.add(t);
                    tracks.add(t);
                }
            }
        }
        if (!instTracks.isEmpty()) {
            if (!tracks.isEmpty()) {
                roll = new NoteRollView(this);
                roll.setTracks(tracks, PitchTranscriber.keyScale(key));
                card.addView(roll, new LinearLayout.LayoutParams(M, Ui.dp(180)));
                rollNow = Ui.text(this, "…", 12, Ui.INK, true);
                card.addView(rollNow, Ui.lp(M, W, 0, 6, 0, 0));
            }

            // piano (deux mains + accords), guitare basse et batterie : jeu en temps réel
            for (NoteRollView.Track tr : instTracks) {
                String ln = tr.name.toLowerCase(Locale.ROOT);
                View inst = null;
                int hDp = 0;
                String title = "";
                if (ln.contains("piano")) {
                    inst = new PianoView(this, tr);
                    hDp = 210;
                    title = "🎹 " + tr.name + " : main gauche = accords, main droite = mélodie ou accompagnement";
                } else if (ln.contains("touba")) {
                    inst = new ToubaView(this, tr);
                    hDp = 240;
                    title = "🪘 " + tr.name + " : Touba grave (gauche) et Touba aigu (droite), joués à la main";
                } else if (ln.contains("batterie") || ln.contains("drum")) {
                    inst = new DrumView(this, tr);
                    hDp = 240;
                    title = "🥁 " + tr.name;
                } else if (ln.contains("basse") || ln.contains("bass")) {
                    inst = new BassView(this, tr);
                    hDp = 130;
                    title = "🎸 " + tr.name;
                }
                if (inst == null) continue;
                card.addView(Ui.text(this, title, 12, Ui.MUTED, true), Ui.lp(M, W, 0, 10, 0, 4));
                card.addView(inst, new LinearLayout.LayoutParams(M, Ui.dp(hDp)));
                instViews.add(inst);
            }
        } else {
            card.addView(Ui.text(this, "Extrayez les notes de ces pistes (bouton orange plus bas) pour les voir défiler.",
                    12, Ui.MUTED, false), Ui.lp(M, W, 0, 0, 0, 4));
        }

        // commandes
        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER_VERTICAL);
        playAllBtn = Ui.text(this, mixPaused ? "▶" : "⏸", 16, Ui.WHITE, true);
        playAllBtn.setGravity(Gravity.CENTER);
        playAllBtn.setBackground(Ui.box(Ui.ORANGE, 14, 0, 0));
        playAllBtn.setPadding(Ui.dp(14), Ui.dp(7), Ui.dp(14), Ui.dp(7));
        playAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePauseAll(); }
        });
        Ui.pressable(playAllBtn);
        ctl.addView(playAllBtn);
        seek = new SeekBar(this);
        seek.setMax(Math.max(1, durMs()));
        seek.setProgress(posMs());
        seek.setProgressTintList(ColorStateList.valueOf(Ui.ORANGE));
        seek.setThumbTintList(ColorStateList.valueOf(Ui.ORANGE));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) { seekAll(progress); updateLive(true); }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) { seeking = false; }
        });
        ctl.addView(seek, new LinearLayout.LayoutParams(0, W, 1f));
        clockLabel = Ui.text(this, "", 11, Ui.MUTED, false);
        ctl.addView(clockLabel);
        TextView stop = Ui.text(this, "■", 16, Ui.INK, true);
        stop.setPadding(Ui.dp(12), Ui.dp(4), Ui.dp(4), Ui.dp(4));
        stop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { stopPlayback(); render(false); }
        });
        ctl.addView(stop);
        card.addView(ctl, Ui.lp(M, W, 0, 10, 0, 0));

        col.addView(card, Ui.lp(M, W, 0, 0, 0, 14));

        // paroles : panneau séparé, façon vidéo / karaoké, qui défile au rythme de la lecture
        Stem lyS = lyricsStem();
        if (lyS != null) col.addView(buildLyricsCard(lyS), Ui.lp(M, W, 0, 0, 0, 14));
        else col.addView(buildNoLyricsCard(), Ui.lp(M, W, 0, 0, 0, 14));
        updateLive(true);
    }

    /** Piste de chant (sinon première piste lisible) sur laquelle chercher les paroles. */
    private Stem vocalStem() {
        Stem v = null;
        for (Stem x : stems) {
            String l = x.name.toLowerCase(Locale.ROOT);
            if (l.contains("chant") && !l.contains("chœur") && !l.contains("choeur") && !l.contains("instrumental")) {
                if (v == null || l.contains("principal")) v = x;
            }
        }
        if (v != null) return v;
        for (Stem x : stems) if (x.file != null && x.file.exists()) return x;
        return null;
    }

    /** Carte « Paroles » affichée quand aucune parole n'a été trouvée : explique pourquoi et permet de relancer. */
    private View buildNoLyricsCard() {
        LinearLayout card = vbox();
        card.setBackground(Ui.box(Ui.INK, 18, Ui.ORANGE, 2));
        card.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
        card.addView(Ui.text(this, "🎤 Paroles", 16, Ui.WHITE, true));
        card.addView(Ui.text(this, analysisTitle(), 12, LY_DIM, false), Ui.lp(M, W, 0, 2, 0, 8));
        final Stem target = vocalStem();
        boolean busy = target != null && target.lyricsBusy;
        String msg;
        if (busy) msg = "Recherche des paroles…";
        else if (lyricsErr != null) msg = "Paroles non trouvées : " + lyricsErr;
        else msg = "Le nom du fichier n'est pas un titre. Écrivez « Artiste - Titre » ci-dessous.";
        card.addView(Ui.text(this, msg, 14, Ui.WHITE, false), Ui.lp(M, W, 0, 4, 0, 10));
        if (target != null && !busy) {
            EditText q = new EditText(this);
            q.setHint("Artiste - Titre");
            q.setHintTextColor(LY_DIM);
            q.setTextColor(Ui.WHITE);
            q.setTextSize(15);
            q.setSingleLine(true);
            q.setText(lyricsQuery);
            q.setBackground(Ui.box(0xFF111111, 12, 0, 0));
            q.setPadding(Ui.dp(12), Ui.dp(9), Ui.dp(12), Ui.dp(9));
            q.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence c, int a1, int b1, int c1) { }
                @Override public void onTextChanged(CharSequence c, int a1, int b1, int c1) { lyricsQuery = c.toString(); }
                @Override public void afterTextChanged(Editable e) { }
            });
            card.addView(q, Ui.lp(M, W, 0, 0, 0, 10));
            TextView b = Ui.text(this, "Chercher les paroles", 15, Ui.WHITE, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(Ui.box(Ui.ORANGE, 14, 0, 0));
            b.setPadding(Ui.dp(14), Ui.dp(9), Ui.dp(14), Ui.dp(9));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { startLyrics(target); }
            });
            Ui.pressable(b);
            card.addView(b);
        }
        return card;
    }

    /** Carte « Paroles » indépendante du lecteur : écran sombre où les paroles défilent comme dans une vidéo. */
    private View buildLyricsCard(Stem ls) {
        LinearLayout card = vbox();
        card.setBackground(Ui.box(Ui.INK, 18, Ui.ORANGE, 2));
        card.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));

        card.addView(Ui.text(this, "🎤 Paroles", 16, Ui.WHITE, true));
        card.addView(Ui.text(this, analysisTitle(), 12, LY_DIM, false), Ui.lp(M, W, 0, 2, 0, 8));

        card.addView(buildLyricsPanel(ls, 320), new LinearLayout.LayoutParams(M, W));

        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER_VERTICAL);
        lyPlayBtn = Ui.text(this, mixPaused ? "▶" : "⏸", 16, Ui.WHITE, true);
        lyPlayBtn.setGravity(Gravity.CENTER);
        lyPlayBtn.setBackground(Ui.box(Ui.ORANGE, 14, 0, 0));
        lyPlayBtn.setPadding(Ui.dp(14), Ui.dp(7), Ui.dp(14), Ui.dp(7));
        lyPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePauseAll(); }
        });
        Ui.pressable(lyPlayBtn);
        ctl.addView(lyPlayBtn);
        lySeek = new SeekBar(this);
        lySeek.setMax(Math.max(1, durMs()));
        lySeek.setProgress(posMs());
        lySeek.setProgressTintList(ColorStateList.valueOf(Ui.ORANGE));
        lySeek.setThumbTintList(ColorStateList.valueOf(Ui.ORANGE));
        lySeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) { seekAll(progress); updateLive(true); }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) { seeking = false; }
        });
        ctl.addView(lySeek, new LinearLayout.LayoutParams(0, W, 1f));
        lyClock = Ui.text(this, "", 11, LY_DIM, false);
        ctl.addView(lyClock);
        card.addView(ctl, Ui.lp(M, W, 0, 10, 0, 0));
        return card;
    }

    // ============================================================ paroles qui défilent dans le lecteur
    /** Paroles sans horodatage, pour la lecture à l'écran. */
    private static String lyricsForReading(String raw) {
        Pattern pat = Pattern.compile("^(\\d+):(\\d{1,2}(?:\\.\\d+)?)\\s+(.*)$");
        StringBuilder sb = new StringBuilder();
        for (String line : raw.split("\n")) {
            Matcher m = pat.matcher(line.trim());
            sb.append(m.matches() ? m.group(3) : line).append('\n');
        }
        return sb.toString().trim();
    }

    private Stem lyricsStem() {
        for (Stem x : stems) if (x.lyrics != null) return x;
        return null;
    }

    /**
     * Panneau de paroles façon karaoké, à placer dans le lecteur à côté des instruments : la ligne chantée
     * est en blanc et centrée, les autres en gris, le tout défile au rythme de la lecture. Un appui sur une
     * ligne saute à ce moment. Sans horodatage, le texte défile proportionnellement à l'avancement.
     */
    private View buildLyricsPanel(Stem ls, int heightDp) {
        final ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.setBackground(Ui.box(0xFF111111, 14, 0, 0));
        LinearLayout inner = vbox();
        inner.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        int pad = Ui.dp(heightDp / 2 - 20);
        inner.addView(new View(this), new LinearLayout.LayoutParams(M, pad));
        List<LyricLine> lines = lyricLines();
        if (!lines.isEmpty()) {
            for (final LyricLine ll : lines) {
                TextView tv = Ui.text(this, ll.text, 20, LY_DIM, true);
                tv.setGravity(Gravity.CENTER);
                tv.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
                tv.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (mix.isEmpty()) return;
                        seekAll((int) (ll.t * 1000));
                        updateLive(true);
                    }
                });
                lyViews.add(tv);
                inner.addView(tv, new LinearLayout.LayoutParams(M, W));
            }
        } else {
            lyPlain = Ui.text(this, lyricsForReading(ls.lyrics), 18, Ui.WHITE, true);
            lyPlain.setGravity(Gravity.CENTER);
            lyPlain.setLineSpacing(0, 1.25f);
            inner.addView(lyPlain, new LinearLayout.LayoutParams(M, W));
        }
        inner.addView(new View(this), new LinearLayout.LayoutParams(M, pad));
        sc.addView(inner, new ViewGroup.LayoutParams(M, W));
        lyScroll = sc;
        LinearLayout box = vbox();
        box.addView(sc, new LinearLayout.LayoutParams(M, Ui.dp(heightDp)));
        if (ls.lyricsSrc != null) {
            box.addView(Ui.text(this, "Paroles · " + ls.lyricsSrc + (ls.lyricsSrc.startsWith("Whisper") ? " (peut contenir des erreurs)" : ""),
                    11, LY_DIM, false), Ui.lp(M, W, 0, 4, 0, 0));
        }
        return box;
    }

    // ============================================================ navigation
    private View buildNav() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Ui.WHITE);
        bar.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
        navItems = new LinearLayout[4];
        navIcons = new IconView[4];
        navLabels = new TextView[4];
        for (int i = 0; i < 4; i++) {
            LinearLayout it = vbox();
            it.setGravity(Gravity.CENTER);
            it.setPadding(0, Ui.dp(7), 0, Ui.dp(6));
            IconView ic = new IconView(this, NAV_ICONS[i], Ui.MUTED);
            it.addView(ic, new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22)));
            TextView t = Ui.text(this, NAV_LABELS[i], 11, Ui.MUTED, false);
            t.setGravity(Gravity.CENTER);
            it.addView(t, Ui.lp(W, W, 0, 2, 0, 0));
            final int idx = i;
            it.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { select(idx); }
            });
            navItems[i] = it;
            navIcons[i] = ic;
            navLabels[i] = t;
            bar.addView(it, Ui.lp(0, W, 4, 0, 4, 0));
            ((LinearLayout.LayoutParams) it.getLayoutParams()).weight = 1f;
        }
        return bar;
    }

    private void updateNav() {
        for (int i = 0; i < 4; i++) {
            boolean on = i == tab;
            navItems[i].setBackground(on ? Ui.box(Ui.YELLOW_PILL, 16, 0, 0) : null);
            navIcons[i].setColor(on ? Ui.INK : Ui.MUTED);
            navLabels[i].setTextColor(on ? Ui.INK : Ui.MUTED);
            navLabels[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private void select(int idx) {
        if (idx == tab) return;
        tab = idx;
        render(true);
    }

    private void openReview(int seg) {
        segment = seg;
        tab = 1;
        render(true);
    }

    // ============================================================ rendu
    private void render(boolean animate) {
        if (renderedTab >= 0 && content.getChildCount() > 0) {
            scrollYs[renderedTab] = content.getChildAt(0).getScrollY();
        }
        homeSepBar = null; homeAnaBar = null; progressBar = null;
        homeSepText = null; homeAnaText = null; progressLabel = null; extractLabel = null;
        homeArt1 = null; homeArt2 = null;
        for (Stem s : stems) { s.bar = null; s.pctLabel = null; s.playLabel = null; s.mixLabel = null; }
        instViews.clear();
        roll = null; rollNow = null; clockLabel = null; lyPrev = null; lyCur = null; lyNext = null;
        playAllBtn = null; seek = null; lyIdx = -2; lastNow = ""; gridLabel = null; gridShownBar = -2;
        lyScroll = null; lyPlain = null; lyViews.clear();
        lyPlayBtn = null; lySeek = null; lyClock = null;

        content.removeAllViews();
        final ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(Ui.CREAM);
        LinearLayout col = vbox();
        col.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(28));
        sv.addView(col, new ViewGroup.LayoutParams(M, W));

        switch (tab) {
            case 0: buildHome(col); break;
            case 1: buildReview(col); break;
            case 2: buildHelp(col); break;
            default: buildProfile(col); break;
        }
        content.addView(sv, new FrameLayout.LayoutParams(M, M));
        renderedTab = tab;
        updateNav();

        final int y = scrollYs[tab];
        sv.post(new Runnable() {
            @Override public void run() { sv.scrollTo(0, y); }
        });
        if (animate) {
            sv.setAlpha(0f);
            sv.animate().alpha(1f).setDuration(180).start();
        }
    }

    private void refreshLive() {
        if (homeSepBar != null) {
            homeSepBar.setProgress(sepPct / 100f, true);
            if (homeSepText != null) homeSepText.setText((int) sepPct + " % · " + sepStatus);
        }
        if (homeAnaBar != null) {
            homeAnaBar.setProgress(anaPct, true);
            if (homeAnaText != null) homeAnaText.setText((int) (anaPct * 100) + " % · " + anaStatus);
        }
        if (progressBar != null) progressBar.setProgress(overallFraction(), true);
        if (progressLabel != null) progressLabel.setText(nextStepLabel());
        for (Stem s : stems) {
            if (s.bar != null) s.bar.setProgress(s.notes != null ? 1f : s.pct, true);
            if (s.pctLabel != null) s.pctLabel.setText(pctText(s));
        }
        if (extractLabel != null) extractLabel.setText(extractText());
    }

    private void postLive() {
        if (sepRunning) WorkService.update(getApplicationContext(), "Séparation · " + (int) sepPct + " % · " + sepStatus);
        else if (anaRunning) WorkService.update(getApplicationContext(), "Analyse · " + (int) (anaPct * 100) + " % · " + anaStatus);
        ui.post(new Runnable() {
            @Override public void run() { refreshLive(); }
        });
    }

    // ============================================================ état
    private boolean hasToken() {
        return !prefs.getString("token", "").trim().isEmpty();
    }

    private boolean anyNotes() {
        for (Stem s : stems) if (s.notes != null) return true;
        return false;
    }

    private int selectedCount() {
        int n = 0;
        for (Stem s : stems) if (s.selected) n++;
        return n;
    }

    private int doneSteps() {
        int n;
        if (!stems.isEmpty()) n = 3;
        else n = (hasToken() ? 1 : 0) + (songUri != null ? 1 : 0);
        if (anyNotes()) n++;
        if (savedOnce) n++;
        return n;
    }

    private float overallFraction() {
        float f = doneSteps();
        if (sepRunning) f += sepPct / 100f;
        else if (anaRunning) f += anaPct;
        return Math.min(1f, f / 5f);
    }

    private String nextStepLabel() {
        if (sepRunning) return "Séparation en cours…";
        if (anaRunning) return "Analyse en cours…";
        if (!stems.isEmpty()) {
            if (!anyNotes()) return "Étape suivante : extraire les notes";
            if (!savedOnce) return "Étape suivante : enregistrer le MIDI";
            return "Tout est terminé";
        }
        if (!hasToken()) return "Étape suivante : ajouter la clé API";
        if (songUri == null) return "Étape suivante : choisir un morceau";
        return "Étape suivante : lancer la séparation";
    }

    private String pctText(Stem s) {
        return s.notes != null ? "100 %" : (int) (s.pct * 100) + " %";
    }

    private String extractText() {
        if (anaRunning) return "Analyse… " + (int) (anaPct * 100) + " %";
        return "Extraire les notes (" + selectedCount() + ")";
    }

    // ============================================================ ACCUEIL
    private void buildHome(LinearLayout col) {
        col.addView(header("Séparer & transcrire", true));
        col.addView(progressCard());

        // ---- Unité 1 : séparation
        boolean tokenOk = hasToken();
        boolean songOk = songUri != null || !stems.isEmpty();
        boolean sepOk = !stems.isEmpty() && !sepRunning;
        int d1 = (tokenOk ? 1 : 0) + (songOk ? 1 : 0) + (sepOk ? 1 : 0);

        View btn1;
        if (sepRunning) {
            btn1 = pillButton("Séparation… " + (int) sepPct + " %", -1, false, null);
        } else if (!tokenOk) {
            btn1 = pillButton("Ajouter la clé API", -1, true, new View.OnClickListener() {
                @Override public void onClick(View v) { select(3); }
            });
        } else if (songUri == null && stems.isEmpty()) {
            btn1 = pillButton("Choisir un morceau", -1, true, new View.OnClickListener() {
                @Override public void onClick(View v) { pickAudio(REQ_SONG); }
            });
        } else if (stems.isEmpty()) {
            btn1 = pillButton("Lancer la séparation", -1, true, new View.OnClickListener() {
                @Override public void onClick(View v) { startSeparation(); }
            });
        } else {
            LinearLayout two = vbox();
            two.addView(pillButton("Terminé · voir les pistes", -1, true, new View.OnClickListener() {
                @Override public void onClick(View v) { openReview(0); }
            }));
            two.addView(pillButton("Nouvelle séparation", IconView.PLUS, true, new View.OnClickListener() {
                @Override public void onClick(View v) { newSeparation(); }
            }), Ui.lp(M, W, 0, 8, 0, 0));
            btn1 = two;
        }
        homeArt1 = new ArtView(this, Ui.YELLOW_BORDER, Ui.WHITE);
        homeArt1.setActive(sepRunning);
        col.addView(unitCard("Unité 1", "Séparer le morceau",
                "Isole voix, basse, batterie et autres instruments.",
                Ui.YELLOW, Ui.INK, d1, 3, homeArt1, btn1), Ui.lp(M, W, 0, 14, 0, 12));

        col.addView(sectionRow("u1a", 1, "Clé API MVSEP",
                tokenOk ? "Enregistrée" : "À renseigner dans Profil",
                stateOf(tokenOk, true), false, null, new View.OnClickListener() {
                    @Override public void onClick(View v) { select(3); }
                }));
        col.addView(sectionRow("u1b", 2, "Morceau",
                songUri != null ? songName : (songOk ? (!stemsTitle.isEmpty() ? stemsTitle : "Piste importée") : "Choisir un fichier audio"),
                stateOf(songOk, tokenOk), false, null, new View.OnClickListener() {
                    @Override public void onClick(View v) { pickAudio(REQ_SONG); }
                }));
        View sepExtra = sepRunning ? runExtra(true) : null;
        col.addView(sectionRow("u1c", 3, "Séparation",
                sepRunning ? "Envoi et traitement chez MVSEP" : (sepOk ? stems.size() + " pistes prêtes" : "Lancer la séparation"),
                sepRunning ? 1 : stateOf(sepOk, tokenOk && songOk), true, sepExtra, new View.OnClickListener() {
                    @Override public void onClick(View v) { startSeparation(); }
                }));

        if (!savedSongs.isEmpty()) {
            col.addView(savedSongsCard(), Ui.lp(M, W, 0, 4, 0, 4));
        }

        // ---- Unité 2 : extraction des notes
        boolean unlocked2 = !stems.isEmpty();
        boolean notes = anyNotes();
        int d2 = (unlocked2 && selectedCount() > 0 ? 1 : 0) + (notes ? 2 : 0);
        View btn2;
        if (!unlocked2) {
            btn2 = pillButton("Séparez d'abord un morceau", IconView.LOCK, false, null);
        } else if (anaRunning) {
            btn2 = pillButton("Analyse… " + (int) (anaPct * 100) + " %", -1, false, null);
        } else if (notes) {
            btn2 = pillButton("Voir les notes", -1, true, new View.OnClickListener() {
                @Override public void onClick(View v) { openReview(1); }
            });
        } else if (selectedCount() == 0) {
            btn2 = pillButton("Choisir les pistes", -1, true, new View.OnClickListener() {
                @Override public void onClick(View v) { openReview(0); }
            });
        } else {
            btn2 = pillButton("Analyser " + selectedCount() + " piste(s)", -1, true, new View.OnClickListener() {
                @Override public void onClick(View v) { startTranscription(); }
            });
        }
        homeArt2 = new ArtView(this, Ui.OLIVE_DARK, Ui.CREAM);
        homeArt2.setActive(anaRunning);
        col.addView(unitCard("Unité 2", "Extraire les notes",
                "Détecte les notes jouées par chaque instrument choisi.",
                Ui.OLIVE, Ui.INK, d2, 3, homeArt2, btn2), Ui.lp(M, W, 0, 10, 0, 12));

        if (unlocked2) {
            col.addView(sectionRow("u2a", 1, "Choisir les pistes",
                    selectedCount() + " cochée(s) sur " + stems.size(),
                    stateOf(selectedCount() > 0, true), false, null, new View.OnClickListener() {
                        @Override public void onClick(View v) { openReview(0); }
                    }));
            View anaExtra = anaRunning ? runExtra(false) : null;
            col.addView(sectionRow("u2b", 2, "Analyse",
                    anaRunning ? "Détection des notes sur le téléphone" : (notes ? "Terminée" : "Extraire les notes des pistes cochées"),
                    anaRunning ? 1 : stateOf(notes, selectedCount() > 0), false, anaExtra, new View.OnClickListener() {
                        @Override public void onClick(View v) { startTranscription(); }
                    }));
            col.addView(sectionRow("u2c", 3, "Résultats",
                    notes ? "Voir les notes détectées" : "Disponibles après l'analyse",
                    stateOf(notes, notes), true, null, new View.OnClickListener() {
                        @Override public void onClick(View v) { if (notes()) openReview(1); }
                    }));
        }

        // ---- Unité 3 : export
        View btn3;
        if (!notes) {
            btn3 = pillButton("Analysez d'abord des pistes", IconView.LOCK, false, null);
        } else {
            btn3 = pillButton(savedOnce ? "MIDI enregistré · en refaire un" : "Enregistrer le MIDI", -1, true,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { openReview(1); }
                    });
        }
        ArtView art3 = new ArtView(this, 0xFF1F4D38, Ui.YELLOW);
        col.addView(unitCard("Unité 3", "Exporter en MIDI",
                "Un fichier par instrument, ou tout en un seul.",
                Ui.GREEN_DARK, Ui.WHITE, savedOnce ? 1 : 0, 1, art3, btn3), Ui.lp(M, W, 0, 10, 0, 0));

        refreshLive();
    }

    private boolean notes() {
        return anyNotes();
    }

    /** 2 = terminé, 1 = en cours, 0 = verrouillé. */
    private int stateOf(boolean done, boolean available) {
        if (done) return 2;
        return available ? 1 : 0;
    }

    private View runExtra(boolean sep) {
        LinearLayout l = vbox();
        BarView b = new BarView(this, Ui.LINE, Ui.ORANGE);
        l.addView(b, Ui.lp(M, Ui.dp(8), 0, 8, 0, 0));
        TextView t = Ui.text(this, "", 11, Ui.MUTED, false);
        l.addView(t, Ui.lp(M, W, 0, 4, 0, 0));
        if (sep) { homeSepBar = b; homeSepText = t; }
        else { homeAnaBar = b; homeAnaText = t; }
        return l;
    }

    private View progressCard() {
        LinearLayout card = vbox();
        card.setBackground(Ui.box(Ui.WHITE, 18, Ui.YELLOW_BORDER, 1));
        card.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = vbox();
        texts.addView(Ui.text(this, "Voir ma progression", 12, Ui.MUTED, false));
        progressLabel = Ui.text(this, nextStepLabel(), 15, Ui.INK, true);
        texts.addView(progressLabel, Ui.lp(W, W, 0, 2, 0, 0));
        top.addView(texts, new LinearLayout.LayoutParams(0, W, 1f));
        top.addView(new IconView(this, IconView.ARROW, Ui.INK), new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22)));
        card.addView(top);

        progressBar = new BarView(this, Ui.TRACK, Ui.ORANGE);
        card.addView(progressBar, Ui.lp(M, Ui.dp(8), 0, 12, 0, 0));
        progressBar.setProgress(overallFraction(), true);
        return card;
    }

    private View unitCard(String label, String title, String sub, int bg, int fg,
                          int done, int count, ArtView art, View button) {
        LinearLayout card = vbox();
        card.setBackground(Ui.box(bg, 22, 0, 0));
        card.setPadding(Ui.dp(16), Ui.dp(16), Ui.dp(16), Ui.dp(16));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left = vbox();
        TextView l = Ui.text(this, label, 11, fg, true);
        l.setAlpha(0.75f);
        left.addView(l);
        left.addView(Ui.text(this, title, 18, fg, true), Ui.lp(W, W, 0, 2, 0, 0));
        TextView s = Ui.text(this, sub, 12, fg, false);
        s.setAlpha(0.85f);
        left.addView(s, Ui.lp(W, W, 0, 4, 0, 0));
        DotsView dots = new DotsView(this);
        dots.set(done, count);
        left.addView(dots, Ui.lp(W, W, 0, 10, 0, 0));
        top.addView(left, new LinearLayout.LayoutParams(0, W, 1f));
        top.addView(art, Ui.lp(Ui.dp(96), Ui.dp(84), 8, 0, 0, 0));
        card.addView(top);
        card.addView(button, Ui.lp(M, W, 0, 14, 0, 0));
        return card;
    }

    private View pillButton(String label, int icon, boolean enabled, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.box(enabled ? Ui.WHITE : 0xB3FFFFFF, 16, 0, 0));
        b.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));
        if (icon >= 0) {
            b.addView(new IconView(this, icon, enabled ? Ui.INK : Ui.MUTED),
                    Ui.lp(Ui.dp(16), Ui.dp(16), 0, 0, 8, 0));
        }
        b.addView(Ui.text(this, label, 14, enabled ? Ui.INK : Ui.MUTED, true));
        if (enabled && l != null) {
            b.setOnClickListener(l);
            Ui.pressable(b);
        }
        return b;
    }

    private View sectionRow(String key, int number, String title, String sub, int state,
                            boolean last, View extra, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        FrameLayout left = new FrameLayout(this);
        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        line.setVisibility(last ? View.INVISIBLE : View.VISIBLE);
        left.addView(line, new FrameLayout.LayoutParams(Ui.dp(2), M, Gravity.CENTER_HORIZONTAL));

        FrameLayout badge = new FrameLayout(this);
        if (state == 2) {
            badge.setBackground(Ui.oval(Ui.GREEN_OK));
            badge.addView(new IconView(this, IconView.CHECK, Ui.WHITE),
                    new FrameLayout.LayoutParams(Ui.dp(16), Ui.dp(16), Gravity.CENTER));
        } else {
            GradientDrawableHolder.apply(badge, state == 1);
            TextView n = Ui.text(this, String.valueOf(number), 12, state == 1 ? Ui.INK : Ui.MUTED, true);
            n.setGravity(Gravity.CENTER);
            badge.addView(n, new FrameLayout.LayoutParams(M, M));
        }
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(Ui.dp(28), Ui.dp(28),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bp.topMargin = Ui.dp(14);
        left.addView(badge, bp);
        row.addView(left, new LinearLayout.LayoutParams(Ui.dp(36), M));

        if (state == 2) {
            if (!seenDone.contains(key)) {
                seenDone.add(key);
                Ui.pop(badge);
            }
        } else {
            seenDone.remove(key);
        }

        LinearLayout card = vbox();
        card.setBackground(Ui.box(Ui.WHITE, 16, state == 1 ? Ui.YELLOW_BORDER : Ui.YELLOW_SOFT, 1.5f));
        card.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.HORIZONTAL);
        inner.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = vbox();
        texts.addView(Ui.text(this, "Section " + number, 11, Ui.MUTED, false));
        texts.addView(Ui.text(this, title, 15, state == 0 ? Ui.MUTED : Ui.INK, true), Ui.lp(W, W, 0, 1, 0, 0));
        TextView st = Ui.text(this, sub, 12, Ui.MUTED, false);
        st.setMaxLines(1);
        st.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(st, Ui.lp(W, W, 0, 2, 0, 0));
        inner.addView(texts, new LinearLayout.LayoutParams(0, W, 1f));
        IconView trail = new IconView(this,
                state == 0 ? IconView.LOCK : (state == 2 ? IconView.CHECK : IconView.CHEVRON),
                state == 2 ? Ui.GREEN_OK : Ui.MUTED);
        trail.setRotation(state == 1 ? -90f : 0f);
        inner.addView(trail, Ui.lp(Ui.dp(20), Ui.dp(20), 8, 0, 0, 0));
        card.addView(inner);
        if (extra != null) card.addView(extra);
        if (click != null) {
            card.setOnClickListener(click);
            Ui.pressable(card);
        }
        row.addView(card, Ui.lp(0, W, 0, 0, 0, 10));
        ((LinearLayout.LayoutParams) card.getLayoutParams()).weight = 1f;
        return row;
    }

    /** Petit utilitaire pour le fond des pastilles numérotées. */
    private static final class GradientDrawableHolder {
        static void apply(View v, boolean current) {
            android.graphics.drawable.GradientDrawable g = Ui.oval(current ? Ui.WHITE : Ui.LINE);
            if (current) g.setStroke(Ui.dp(2), Ui.YELLOW_BORDER);
            v.setBackground(g);
        }
    }

    // ============================================================ PISTES (Review)
    private void buildReview(LinearLayout col) {
        col.addView(header("Pistes", false));
        col.addView(segmented("Pistes", "Notes", segment));
        buildPlayer(col);
        if (segment == 0) buildStems(col);
        else buildNotes(col);
    }

    private View segmented(String a, String b, int sel) {
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(Ui.box(Ui.TRACK, 14, 0, 0));
        track.setPadding(Ui.dp(4), Ui.dp(4), Ui.dp(4), Ui.dp(4));
        String[] labels = {a, b};
        for (int i = 0; i < 2; i++) {
            TextView t = Ui.text(this, labels[i], 14, i == sel ? Ui.INK : Ui.MUTED, i == sel);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(9), 0, Ui.dp(9));
            if (i == sel) t.setBackground(Ui.box(Ui.WHITE, 11, Ui.LINE, 1));
            final int idx = i;
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (segment != idx) { segment = idx; render(false); }
                }
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, W, 1f);
            track.addView(t, p);
        }
        LinearLayout.LayoutParams lp = Ui.lp(M, W, 0, 0, 0, 16);
        track.setLayoutParams(lp);
        return track;
    }

    private void buildStems(LinearLayout col) {
        col.addView(Ui.text(this, "Piste à la une", 16, Ui.INK, true), Ui.lp(W, W, 0, 0, 0, 8));

        LinearLayout feat = new LinearLayout(this);
        feat.setOrientation(LinearLayout.HORIZONTAL);
        feat.setGravity(Gravity.CENTER_VERTICAL);
        feat.setBackground(Ui.box(Ui.WHITE, 18, Ui.YELLOW_BORDER, 1.5f));
        feat.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(10), Ui.dp(14));
        LinearLayout ft = vbox();
        if (stems.isEmpty()) {
            ft.addView(Ui.text(this, "Aucune piste pour l'instant", 16, Ui.INK, true));
            TextView d = Ui.text(this, "Séparez un morceau depuis l'accueil ou importez une piste déjà isolée.", 12, Ui.MUTED, false);
            ft.addView(d, Ui.lp(W, W, 0, 4, 0, 0));
        } else {
            Stem f = stems.get(0);
            LinearLayout tags = new LinearLayout(this);
            tags.setOrientation(LinearLayout.HORIZONTAL);
            tags.addView(pill(f.poly ? "POLY" : "MONO", Ui.YELLOW_SOFT, Ui.INK));
            tags.addView(pill(f.name, Ui.TRACK, Ui.MUTED), Ui.lp(W, W, 6, 0, 0, 0));
            ft.addView(tags);
            ft.addView(Ui.text(this, f.notes != null ? f.name + " · " + f.notes.size() + " notes" : f.name, 18, Ui.INK, true),
                    Ui.lp(W, W, 0, 8, 0, 0));
            ft.addView(Ui.text(this, f.notes != null ? "Analyse terminée" : "Prête à être analysée", 12, Ui.MUTED, false),
                    Ui.lp(W, W, 0, 3, 0, 0));
        }
        feat.addView(ft, new LinearLayout.LayoutParams(0, W, 1f));
        feat.addView(new ArtView(this, Ui.YELLOW, Ui.OLIVE_DARK), Ui.lp(Ui.dp(76), Ui.dp(68), 8, 0, 0, 0));
        col.addView(feat);

        // « Mes pistes » + bouton Importer
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(this, "Mes pistes", 16, Ui.INK, true), new LinearLayout.LayoutParams(0, W, 1f));
        LinearLayout add = new LinearLayout(this);
        add.setOrientation(LinearLayout.HORIZONTAL);
        add.setGravity(Gravity.CENTER_VERTICAL);
        add.setBackground(Ui.box(Ui.WHITE, 14, Ui.YELLOW_BORDER, 1));
        add.setPadding(Ui.dp(12), Ui.dp(7), Ui.dp(14), Ui.dp(7));
        add.addView(new IconView(this, IconView.PLUS, Ui.INK), Ui.lp(Ui.dp(14), Ui.dp(14), 0, 0, 6, 0));
        add.addView(Ui.text(this, "Importer", 13, Ui.INK, true));
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickAudio(REQ_STEM); }
        });
        Ui.pressable(add);
        head.addView(add);
        col.addView(head, Ui.lp(M, W, 0, 20, 0, 10));

        // grille 2 colonnes
        for (int i = 0; i < stems.size(); i += 2) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.addView(stemCard(stems.get(i)), Ui.lp(0, W, 0, 0, 6, 12));
            ((LinearLayout.LayoutParams) r.getChildAt(0).getLayoutParams()).weight = 1f;
            if (i + 1 < stems.size()) {
                r.addView(stemCard(stems.get(i + 1)), Ui.lp(0, W, 6, 0, 0, 12));
            } else {
                r.addView(new View(this), Ui.lp(0, 1, 6, 0, 0, 0));
            }
            ((LinearLayout.LayoutParams) r.getChildAt(1).getLayoutParams()).weight = 1f;
            col.addView(r);
        }

        if (!stems.isEmpty()) {
            col.addView(pillButtonYellow(saving ? "Enregistrement…" : "Télécharger les pistes (dossier Separonsta)",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { downloadStems(); }
                    }), Ui.lp(M, W, 0, 0, 0, 4));
            col.addView(Ui.text(this, "Chaque piste est enregistrée en MP3 dans Musique/Separonsta/<titre>/<instrument>. "
                    + "Si vous rajoutez le même morceau, elles sont relues sans nouvelle séparation.", 11, Ui.MUTED, false),
                    Ui.lp(M, W, 0, 0, 0, 12));
            TextView b = Ui.text(this, extractText(), 15, Ui.WHITE, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(Ui.box(anaRunning ? 0xFFF0B48C : Ui.ORANGE, 18, 0, 0));
            b.setPadding(0, Ui.dp(14), 0, Ui.dp(14));
            if (!anaRunning) {
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { startTranscription(); }
                });
                Ui.pressable(b);
            }
            extractLabel = b;
            col.addView(b, Ui.lp(M, W, 0, 6, 0, 0));
        }

        col.addView(pillButtonYellow("Nouvelle séparation", new View.OnClickListener() {
            @Override public void onClick(View v) { newSeparation(); }
        }), Ui.lp(M, W, 0, 12, 0, 0));
        if (!savedSongs.isEmpty()) {
            col.addView(savedSongsCard(), Ui.lp(M, W, 0, 14, 0, 0));
        }

        for (final Stem s : stems) {
            if (s.lyrics == null) continue;
            LinearLayout lc = vbox();
            lc.setBackground(Ui.box(Ui.WHITE, 18, Ui.YELLOW_BORDER, 1.5f));
            lc.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
            lc.addView(Ui.text(this, "Paroles · " + s.name, 16, Ui.INK, true));
            TextView t = Ui.text(this, s.lyrics, 13, Ui.INK, false);
            t.setTextIsSelectable(true);
            lc.addView(t, Ui.lp(M, W, 0, 8, 0, 6));
            lc.addView(Ui.text(this, (s.lyricsSrc != null ? "Source : " + s.lyricsSrc + (s.lyricsSrc.startsWith("Whisper") ? " : peut contenir des erreurs." : ".") : "Peut contenir des erreurs."), 11, Ui.MUTED, false));
            col.addView(lc, Ui.lp(M, W, 0, 14, 0, 0));
        }
    }

    // ============================================================ paroles (LRCLIB / Lyrics.ovh / Whisper)
    /** Durée de la piste en secondes (0 si inconnue). */
    private static int durationSec(File f) {
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            String d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Math.round(Long.parseLong(d) / 1000f);
        } catch (Throwable t) {
            return 0;
        } finally {
            try { r.release(); } catch (Throwable ignored) { }
        }
    }

    /**
     * Cherche les paroles d'une piste : LRCLIB, puis Lyrics.ovh (gratuits, sans clé), puis, si
     * {@code allowWhisper} et qu'une clé Groq est saisie, écriture par Whisper. Renvoie null si
     * tout va bien, sinon le message d'erreur. À appeler hors du fil principal.
     */
    private String fetchLyrics(Stem s, boolean allowWhisper) {
        String qName = (lyricsQuery != null && !lyricsQuery.trim().isEmpty()) ? lyricsQuery.trim() : analysisTitle();
        String[] an = LyricsClient.splitName(qName);
        LyricsClient.Result r = LyricsClient.fetch(an[1], an[0], durationSec(s.file));
        String txt = null;
        String src = null;
        if (r != null) {
            txt = r.text;
            src = r.source;
        } else if (allowWhisper) {
            String token = prefs.getString("groq_token", "").trim();
            String lang = prefs.getString("groq_lang", "").trim().toLowerCase(Locale.ROOT);
            if (token.isEmpty()) {
                return "paroles introuvables en ligne pour « " + qName
                        + " » (nom attendu : Artiste - Titre). Ajoutez une clé Groq (Profil) pour les écrire à l'oreille.";
            }
            try {
                txt = GroqClient.transcribe(token, s.file, lang);
                src = "Whisper (Groq)";
                if (txt.isEmpty()) txt = "Aucune parole détectée.";
            } catch (Exception e) {
                return "Erreur Groq : " + e.getMessage();
            }
        } else {
            return "paroles introuvables en ligne";
        }
        s.lyrics = txt;
        s.lyricsSrc = src;
        String title = analysisTitle();
        try { NoteStore.saveLyrics(getApplicationContext(), title, s.name, s.lyrics); } catch (Throwable ignored) { }
        // paroles aussi enregistrées en PDF, nommé d'après le morceau, dans le dossier du morceau
        try {
            StemStore.saveLyricsPdf(getApplicationContext(), title,
                    LyricsPdf.build(title, s.lyricsSrc, lyricsForReading(s.lyrics)));
            lyricsPdfSaved = true;
        } catch (Throwable t) {
            lyricsPdfSaved = false;
        }
        return null;
    }

    private void startLyrics(final Stem s) {
        if (s.lyricsBusy) return;
        s.lyricsBusy = true;
        render(false);
        toast("Recherche des paroles…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String err = fetchLyrics(s, true);
                    lyricsErr = err;
                    if (err == null) toastLater("Paroles prêtes (" + s.lyricsSrc + ")" + (lyricsPdfSaved ? " · PDF enregistré" : "") + " : voir la carte Paroles du lecteur");
                    else toastLater(err);
                } finally {
                    s.lyricsBusy = false;
                    ui.post(new Runnable() {
                        @Override public void run() { render(false); }
                    });
                }
            }
        }).start();
    }

    /** Après une séparation : cherche tout seul les paroles de la piste de chant (LRCLIB / Lyrics.ovh). */
    private void autoLyrics() {
        Stem v = null;
        for (Stem x : stems) {
            String l = x.name.toLowerCase(Locale.ROOT);
            if (l.contains("chant") && !l.contains("chœur") && !l.contains("choeur") && !l.contains("instrumental")) {
                if (v == null || l.contains("principal")) v = x;
            }
        }
        if (v == null || v.lyrics != null || v.lyricsBusy || v.file == null || !v.file.exists()) return;
        final Stem target = v;
        target.lyricsBusy = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String aerr = fetchLyrics(target, false);
                    lyricsErr = aerr;
                    if (aerr == null) toastLater("Paroles trouvées (" + target.lyricsSrc + ")" + (lyricsPdfSaved ? " · PDF enregistré" : ""));
                } finally {
                    target.lyricsBusy = false;
                    ui.post(new Runnable() {
                        @Override public void run() { render(false); }
                    });
                }
            }
        }).start();
    }

    private View stemCard(final Stem s) {
        LinearLayout card = vbox();
        card.setBackground(s.selected ? Ui.box(Ui.WHITE, 18, Ui.ORANGE, 2)
                : Ui.box(Ui.WHITE, 18, Ui.YELLOW_SOFT, 1.5f));
        card.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
        TextView name = Ui.text(this, s.name, 15, Ui.INK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(name);

        TextView play = Ui.text(this, playText(s), 12, Ui.WHITE, true);
        play.setBackground(Ui.box(Ui.ORANGE, 12, 0, 0));
        play.setPadding(Ui.dp(10), Ui.dp(6), Ui.dp(10), Ui.dp(6));
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePlay(s); }
        });
        s.playLabel = play;
        card.addView(play, Ui.lp(W, W, 0, 8, 0, 0));

        boolean inMix = mix.containsKey(s);
        TextView mixBtn = Ui.text(this, mixText(s), 11, inMix ? Ui.WHITE : Ui.INK, true);
        mixBtn.setBackground(Ui.box(inMix ? Ui.GREEN_OK : Ui.YELLOW_SOFT, 12, 0, 0));
        mixBtn.setPadding(Ui.dp(10), Ui.dp(5), Ui.dp(10), Ui.dp(5));
        mixBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleMix(s); }
        });
        s.mixLabel = mixBtn;
        card.addView(mixBtn, Ui.lp(W, W, 0, 6, 0, 0));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        String state = anaRunning && s.selected && s.notes == null ? "En analyse…"
                : (s.notes != null ? s.notes.size() + " notes" : "Non analysée");
        row.addView(Ui.text(this, state, 11, Ui.MUTED, false), new LinearLayout.LayoutParams(0, W, 1f));
        s.pctLabel = Ui.text(this, pctText(s), 11, Ui.INK, true);
        row.addView(s.pctLabel);
        card.addView(row, Ui.lp(M, W, 0, 4, 0, 6));

        s.bar = new BarView(this, Ui.TRACK, Ui.ORANGE);
        s.bar.setProgress(s.notes != null ? 1f : s.pct, false);
        card.addView(s.bar, Ui.lp(M, Ui.dp(6), 0, 0, 0, 10));

        TextView mode = Ui.text(this, (s.poly ? "Poly" : "Mono") + " · changer", 11, Ui.INK, true);
        mode.setBackground(Ui.box(Ui.YELLOW_SOFT, 10, 0, 0));
        mode.setPadding(Ui.dp(9), Ui.dp(4), Ui.dp(9), Ui.dp(4));
        mode.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (anaRunning) return;
                s.poly = !s.poly;
                render(false);
            }
        });
        card.addView(mode, Ui.lp(W, W, 0, 0, 0, 0));

        TextView ly = Ui.text(this, s.lyricsBusy ? "Paroles…" : (s.lyrics != null ? "Paroles ✓" : "Paroles"),
                11, Ui.INK, true);
        ly.setBackground(Ui.box(Ui.YELLOW_SOFT, 10, 0, 0));
        ly.setPadding(Ui.dp(9), Ui.dp(4), Ui.dp(9), Ui.dp(4));
        ly.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startLyrics(s); }
        });
        card.addView(ly, Ui.lp(W, W, 0, 6, 0, 0));

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (anaRunning) return;
                s.selected = !s.selected;
                render(false);
            }
        });
        Ui.pressable(card);
        return card;
    }

    private void buildNotes(LinearLayout col) {
        final List<String> names = new ArrayList<>();
        final List<List<PitchTranscriber.Note>> tracks = new ArrayList<>();

        // Une seule tonalité pour tout le morceau : calculée sur les notes de tous les instruments (sans la batterie)
        final String songKey = songKey();
        final boolean snap = prefs.getBoolean("snap_key", false);
        if (anyNotes()) {
            LinearLayout kc = vbox();
            kc.setBackground(Ui.box(Ui.WHITE, 18, Ui.ORANGE, 2));
            kc.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
            kc.addView(Ui.text(this, "Tonalité du morceau (la même pour tous les instruments)", 12, Ui.MUTED, false));
            kc.addView(Ui.text(this, songKey, 22, Ui.INK, true), Ui.lp(M, W, 0, 2, 0, 0));
            if (PitchTranscriber.keyScale(songKey) != null) {
                kc.addView(Ui.text(this, snap
                        ? "Les notes hors tonalité sont ramenées sur la gamme, dans l'aperçu et dans les fichiers .mid."
                        : "Les notes hors tonalité sont conservées telles que détectées.", 11, Ui.MUTED, false),
                        Ui.lp(M, W, 0, 4, 0, 8));
                kc.addView(pillButtonYellow(snap ? "Caler sur la tonalité : activé" : "Caler sur la tonalité : désactivé",
                        new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                prefs.edit().putBoolean("snap_key", !snap).apply();
                                render(false);
                            }
                        }));
            }
            col.addView(kc, Ui.lp(M, W, 0, 0, 0, 12));
        }

        for (final Stem s : stems) {
            if (s.notes == null) continue;
            final boolean drum = isDrums(s);
            List<PitchTranscriber.Note> base = notesOf(s);
            List<String> labels = new ArrayList<>();
            List<List<PitchTranscriber.Note>> lists = new ArrayList<>();
            labels.add(s.name);
            if (drum) {
                // batterie et Touba : deux cartes et deux pistes .mid séparées
                lists.add(DrumTranscriber.kitOnly(base));
                labels.add("Touba");
                lists.add(DrumTranscriber.toubaOnly(base));
            } else {
                lists.add(base);
            }
            for (int e = 0; e < labels.size(); e++) {
            final String label = labels.get(e);
            final List<PitchTranscriber.Note> shown = lists.get(e);
            if (e == 1 && shown.isEmpty()) continue;
            names.add(label);
            tracks.add(shown);

            LinearLayout card = vbox();
            card.setBackground(Ui.box(Ui.WHITE, 18, Ui.YELLOW_BORDER, 1.5f));
            card.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(Ui.text(this, label, 17, Ui.INK, true), new LinearLayout.LayoutParams(0, W, 1f));
            top.addView(pill(shown.size() + (drum ? " coups" : " notes"), Ui.YELLOW_SOFT, Ui.INK));
            card.addView(top);
            if (!drum) {
                card.addView(Ui.text(this, "Tonalité du morceau : " + songKey, 15, Ui.INK, true),
                        Ui.lp(M, W, 0, 6, 0, 0));
            }
            if (!s.engine.isEmpty()) {
                card.addView(Ui.text(this, "Moteur : " + s.engine, 11, Ui.MUTED, false), Ui.lp(M, W, 0, 2, 0, 0));
            }
            TextView list = Ui.text(this, drum ? describeDrums(shown) : describe(shown), 12, Ui.INK, false);
            list.setTypeface(Typeface.MONOSPACE);
            list.setTextIsSelectable(true);
            card.addView(list, Ui.lp(M, W, 0, 10, 0, 10));
            card.addView(pillButtonYellow("Enregistrer " + label + " en .mid", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    List<List<PitchTranscriber.Note>> t1 = new ArrayList<>();
                    t1.add(shown);
                    saveMidi(MidiWriter.write(Collections.singletonList(label), t1), label);
                }
            }));
            col.addView(card, Ui.lp(M, W, 0, 0, 0, 12));
            }
        }
        if (tracks.isEmpty()) {
            LinearLayout empty = vbox();
            empty.setBackground(Ui.box(Ui.WHITE, 18, Ui.YELLOW_SOFT, 1.5f));
            empty.setPadding(Ui.dp(16), Ui.dp(16), Ui.dp(16), Ui.dp(16));
            empty.addView(Ui.text(this, "Aucune note pour l'instant", 16, Ui.INK, true));
            empty.addView(Ui.text(this, "Cochez des pistes dans l'onglet Pistes, puis lancez l'extraction.", 12, Ui.MUTED, false),
                    Ui.lp(W, W, 0, 4, 0, 0));
            col.addView(empty);
        } else if (tracks.size() > 1) {
            TextView b = Ui.text(this, "Tout enregistrer (un seul .mid)", 15, Ui.WHITE, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(Ui.box(Ui.ORANGE, 18, 0, 0));
            b.setPadding(0, Ui.dp(14), 0, Ui.dp(14));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    saveMidi(MidiWriter.write(names, tracks), "stemnotes_toutes_pistes");
                }
            });
            Ui.pressable(b);
            col.addView(b, Ui.lp(M, W, 0, 4, 0, 0));
        }
    }

    private View pillButtonYellow(String label, View.OnClickListener l) {
        TextView b = Ui.text(this, label, 14, Ui.INK, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.box(Ui.YELLOW_PILL, 14, 0, 0));
        b.setPadding(Ui.dp(12), Ui.dp(11), Ui.dp(12), Ui.dp(11));
        b.setOnClickListener(l);
        Ui.pressable(b);
        return b;
    }

    private TextView pill(String text, int bg, int fg) {
        TextView t = Ui.text(this, text, 11, fg, true);
        t.setBackground(Ui.box(bg, 10, 0, 0));
        t.setPadding(Ui.dp(9), Ui.dp(3), Ui.dp(9), Ui.dp(3));
        return t;
    }

    private String describeDrums(List<PitchTranscriber.Note> notes) {
        if (notes.isEmpty()) return "Aucun coup détecté.";
        StringBuilder sb = new StringBuilder();
        int max = Math.min(notes.size(), 40);
        for (int i = 0; i < max; i++) {
            PitchTranscriber.Note n = notes.get(i);
            int min = (int) (n.start / 60);
            double sec = n.start - min * 60;
            sb.append(String.format(Locale.US, "%d:%05.2f  %s\n", min, sec, DrumTranscriber.nameOf(n.pitch)));
        }
        if (notes.size() > max) sb.append("… +").append(notes.size() - max).append(" dans le .mid");
        return sb.toString().trim();
    }

    private String describe(List<PitchTranscriber.Note> notes) {
        if (notes.isEmpty()) return "Aucune note détectée.";
        StringBuilder sb = new StringBuilder();
        int max = Math.min(notes.size(), 40);
        for (int i = 0; i < max; i++) {
            PitchTranscriber.Note n = notes.get(i);
            int min = (int) (n.start / 60);
            double sec = n.start - min * 60;
            sb.append(String.format(Locale.US, "%d:%05.2f  %-6s %.2f s\n",
                    min, sec, PitchTranscriber.noteName(n.pitch), n.end - n.start));
        }
        if (notes.size() > max) sb.append("… +").append(notes.size() - max).append(" dans le .mid");
        return sb.toString().trim();
    }

    // ============================================================ AIDE
    private void buildHelp(LinearLayout col) {
        col.addView(header("Aide", false));
        String[] titles = {"Comment ça marche", "Clé API MVSEP", "Mono ou Poly ?", "Pistes importées", "Limites"};
        String[] bodies = {
                "1. Ajoutez votre clé API dans Profil.\n2. Choisissez un morceau et lancez la séparation.\n3. Cochez les instruments voulus dans Pistes, choisissez Mono ou Poly, puis extrayez les notes.\n4. Enregistrez le fichier .mid.",
                "Créez un compte gratuit sur mvsep.com et copiez la clé depuis mvsep.com/user-api. La séparation passe par une file d'attente : elle peut durer plusieurs minutes.",
                "Mono : voix, basse, mélodie jouée une note à la fois.\nPoly : piano, guitare, accords (plusieurs notes en même temps).",
                "Vous pouvez importer une piste déjà isolée (depuis MVSEP, Vocal Remover…) pour l'analyser sans passer par MVSEP, même hors ligne.",
                "La détection est approximative sur les mélanges denses ; elle marche mieux sur des pistes bien isolées. Pendant l'attente chez MVSEP, la barre est une estimation."
        };
        int[] colors = {Ui.OLIVE, Ui.ORANGE, Ui.GREEN_DARK, Ui.YELLOW_BORDER, Ui.OLIVE_DARK};
        int[] icons = {IconView.HOME, IconView.USER, IconView.BARS, IconView.PLUS, IconView.LOCK};
        for (int i = 0; i < titles.length; i++) {
            col.addView(helpRow(i, titles[i], bodies[i], colors[i], icons[i]), Ui.lp(M, W, 0, 0, 0, 10));
        }
    }

    private View helpRow(final int idx, String title, String body, int color, int icon) {
        LinearLayout card = vbox();
        card.setBackground(Ui.box(Ui.WHITE, 16, Ui.YELLOW_SOFT, 1.5f));
        card.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout ic = new FrameLayout(this);
        ic.setBackground(Ui.box(color, 10, 0, 0));
        ic.addView(new IconView(this, icon, Ui.WHITE), new FrameLayout.LayoutParams(Ui.dp(18), Ui.dp(18), Gravity.CENTER));
        head.addView(ic, Ui.lp(Ui.dp(36), Ui.dp(36), 0, 0, 12, 0));
        head.addView(Ui.text(this, title, 15, Ui.INK, true), new LinearLayout.LayoutParams(0, W, 1f));
        final IconView chev = new IconView(this, IconView.CHEVRON, Ui.MUTED);
        chev.setRotation(helpOpen[idx] ? 180f : 0f);
        head.addView(chev, new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22)));
        card.addView(head);

        final TextView tv = Ui.text(this, body, 13, Ui.MUTED, false);
        tv.setLineSpacing(0f, 1.15f);
        tv.setVisibility(helpOpen[idx] ? View.VISIBLE : View.GONE);
        card.addView(tv, Ui.lp(M, W, 0, 10, 0, 0));

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                helpOpen[idx] = !helpOpen[idx];
                tv.setVisibility(helpOpen[idx] ? View.VISIBLE : View.GONE);
                chev.animate().rotation(helpOpen[idx] ? 180f : 0f).setDuration(200).start();
            }
        });
        Ui.pressable(card);
        return card;
    }

    // ============================================================ PROFIL
    private void buildProfile(LinearLayout col) {
        col.addView(header("Profil", false));

        LinearLayout who = new LinearLayout(this);
        who.setOrientation(LinearLayout.HORIZONTAL);
        who.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout av = new FrameLayout(this);
        av.setBackground(Ui.oval(Ui.OLIVE));
        av.addView(new IconView(this, IconView.USER, Ui.WHITE), new FrameLayout.LayoutParams(Ui.dp(32), Ui.dp(32), Gravity.CENTER));
        who.addView(av, Ui.lp(Ui.dp(64), Ui.dp(64), 0, 0, 14, 0));
        LinearLayout wt = vbox();
        wt.addView(Ui.text(this, "Mon espace", 18, Ui.INK, true));
        wt.addView(Ui.text(this, "Réglages et statistiques", 12, Ui.MUTED, false), Ui.lp(W, W, 0, 2, 0, 0));
        who.addView(wt);
        col.addView(who, Ui.lp(M, W, 0, 0, 0, 16));

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.addView(statCard("Séparations", prefs.getInt("sep_count", 0)), Ui.lp(0, W, 0, 0, 6, 0));
        stats.addView(statCard("Notes extraites", prefs.getInt("notes_total", 0)), Ui.lp(0, W, 6, 0, 0, 0));
        ((LinearLayout.LayoutParams) stats.getChildAt(0).getLayoutParams()).weight = 1f;
        ((LinearLayout.LayoutParams) stats.getChildAt(1).getLayoutParams()).weight = 1f;
        col.addView(stats, Ui.lp(M, W, 0, 0, 0, 16));

        LinearLayout card = vbox();
        card.setBackground(Ui.box(Ui.WHITE, 18, Ui.YELLOW_BORDER, 1.5f));
        card.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        card.addView(Ui.text(this, "Réglages MVSEP", 16, Ui.INK, true));
        card.addView(field("Clé API (mvsep.com/user-api)", "token", "", false));
        card.addView(field("Type de séparation (sep_type) : 63 = chant/basse/batterie/guitare/piano · 30 = Ensemble All-In, plus lent mais sépare mieux le piano des autres instruments", "sep_type", "63", true));
        card.addView(field("Option du modèle (add_opt1, facultatif)", "opt1", "", false));
        col.addView(card);

        LinearLayout g = vbox();
        g.setBackground(Ui.box(Ui.WHITE, 18, Ui.YELLOW_BORDER, 1.5f));
        g.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        g.addView(Ui.text(this, "Paroles de secours : Whisper (Groq, facultatif)", 16, Ui.INK, true));
        g.addView(field("Clé API Groq (console.groq.com/keys)", "groq_token", "", false));
        g.addView(field("Langue des paroles (fr, en… vide = automatique)", "groq_lang", "", false));
        col.addView(g, Ui.lp(M, W, 0, 12, 0, 0));
    }

    private View statCard(String label, int value) {
        LinearLayout c = vbox();
        c.setBackground(Ui.box(Ui.YELLOW, 18, 0, 0));
        c.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
        c.addView(Ui.text(this, String.valueOf(value), 24, Ui.INK, true));
        c.addView(Ui.text(this, label, 12, Ui.INK, false));
        return c;
    }

    private View field(String label, final String key, String def, boolean numeric) {
        LinearLayout l = vbox();
        l.addView(Ui.text(this, label, 12, Ui.MUTED, false), Ui.lp(W, W, 0, 12, 0, 4));
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setTextSize(14);
        e.setTextColor(Ui.INK);
        e.setBackground(Ui.box(Ui.CREAM, 12, Ui.YELLOW_SOFT, 1.5f));
        e.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
        if (numeric) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(prefs.getString(key, def));
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                prefs.edit().putString(key, s.toString().trim()).apply();
            }
        });
        l.addView(e, new LinearLayout.LayoutParams(M, W));
        return l;
    }

    // ============================================================ en-tête commun
    private View header(String title, boolean chevron) {
        LinearLayout wrap = vbox();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout logo = new FrameLayout(this);
        logo.setBackground(Ui.oval(Ui.OLIVE));
        logo.addView(new IconView(this, IconView.NOTE, Ui.WHITE),
                new FrameLayout.LayoutParams(Ui.dp(22), Ui.dp(22), Gravity.CENTER));
        row.addView(logo, new LinearLayout.LayoutParams(Ui.dp(40), Ui.dp(40)));
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        row.addView(chip(false, prefs.getInt("sep_count", 0)));
        row.addView(chip(true, prefs.getInt("notes_total", 0)), Ui.lp(W, W, 8, 0, 0, 0));
        wrap.addView(row);

        LinearLayout trow = new LinearLayout(this);
        trow.setOrientation(LinearLayout.HORIZONTAL);
        trow.setGravity(Gravity.CENTER_VERTICAL);
        trow.addView(Ui.text(this, title, 24, Ui.INK, true));
        if (chevron) trow.addView(new IconView(this, IconView.CHEVRON, Ui.INK), Ui.lp(Ui.dp(22), Ui.dp(22), 4, 0, 0, 0));
        wrap.addView(trow, Ui.lp(M, W, 0, 14, 0, 4));
        return wrap;
    }

    private View chip(boolean red, int value) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setBackground(Ui.box(Ui.WHITE, 18, Ui.YELLOW_BORDER, 1));
        c.setPadding(Ui.dp(10), Ui.dp(6), Ui.dp(12), Ui.dp(6));
        if (red) {
            FrameLayout b = new FrameLayout(this);
            b.setBackground(Ui.oval(Ui.RED));
            b.addView(new IconView(this, IconView.NOTE, Ui.WHITE),
                    new FrameLayout.LayoutParams(Ui.dp(13), Ui.dp(13), Gravity.CENTER));
            c.addView(b, new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(20)));
        } else {
            c.addView(new IconView(this, IconView.FLAME, Ui.ORANGE), new LinearLayout.LayoutParams(Ui.dp(18), Ui.dp(18)));
        }
        c.addView(Ui.text(this, String.valueOf(value), 14, Ui.INK, true), Ui.lp(W, W, 6, 0, 0, 0));
        return c;
    }

    // ============================================================ fichiers
    private void pickAudio(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        startActivityForResult(i, req);
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();

        if (req == REQ_SONG) {
            songUri = uri;
            songName = displayName(uri);
            render(false);
        } else if (req == REQ_STEM) {
            if (busy) { toast("Une tâche est en cours"); return; }
            busy = true;
            final String name = displayName(uri);
            final int id = ++importCounter;
            exec.execute(new Runnable() {
                @Override public void run() {
                    try {
                        final File f = copyToCache(uri, "import_" + id);
                        ui.post(new Runnable() {
                            @Override public void run() {
                                stems.add(new Stem(name, f));
                                stemsSaved = false;
                                stems.get(stems.size() - 1).poly = guessPoly(name);
                                render(false);
                                toast("Piste importée : " + name);
                            }
                        });
                    } catch (Throwable e) {
                        toastLater("Erreur : " + e.getMessage());
                    } finally {
                        busy = false;
                    }
                }
            });
        } else if (req == REQ_SAVE) {
            try {
                OutputStream os = getContentResolver().openOutputStream(uri);
                try {
                    os.write(pendingMidi);
                } finally {
                    os.close();
                }
                savedOnce = true;
                toast("Fichier MIDI enregistré");
                render(false);
            } catch (Exception e) {
                toast("Échec de l'enregistrement : " + e.getMessage());
            }
        }
    }

    private boolean guessPoly(String name) {
        String low = name.toLowerCase(Locale.ROOT);
        return low.contains("piano") || low.contains("other") || low.contains("guitar")
                || low.contains("guitare") || low.contains("key") || low.contains("instrum")
                || low.contains("music") || low.contains("clavier") || low.contains("synth")
                || low.contains("orgue") || low.contains("organ") || low.contains("cordes")
                || low.contains("string") || low.contains("autres");
    }

    private String displayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return "audio";
    }

    private File copyToCache(Uri uri, String name) throws Exception {
        File out = new File(getCacheDir(), name);
        InputStream in = getContentResolver().openInputStream(uri);
        FileOutputStream os = new FileOutputStream(out);
        try {
            byte[] b = new byte[65536];
            int r;
            while ((r = in.read(b)) > 0) os.write(b, 0, r);
        } finally {
            os.close();
            in.close();
        }
        return out;
    }

    private static void copyFile(File from, File to) throws java.io.IOException {
        InputStream in = new java.io.FileInputStream(from);
        FileOutputStream os = new FileOutputStream(to);
        try {
            byte[] b = new byte[65536];
            int r;
            while ((r = in.read(b)) > 0) os.write(b, 0, r);
        } finally {
            os.close();
            in.close();
        }
    }

    private void saveMidi(byte[] data, String name) {
        pendingMidi = data;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/midi");
        i.putExtra(Intent.EXTRA_TITLE, name.replaceAll("[^A-Za-z0-9_-]", "_") + ".mid");
        startActivityForResult(i, REQ_SAVE);
    }

    // ============================================================ séparation MVSEP
    /** Nom de fichier avec une vraie extension audio (MVSEP refuse un fichier sans extension). */
    private String uploadName(Uri uri) {
        String ext = "";
        String n = songName == null ? "" : songName;
        int dot = n.lastIndexOf('.');
        if (dot >= 0 && dot < n.length() - 1) ext = n.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!ext.matches("mp3|wav|flac|m4a|mp4|aac|ogg|opus")) {
            String t = getContentResolver().getType(uri);
            t = t == null ? "" : t.toLowerCase(Locale.ROOT);
            if (t.contains("wav")) ext = "wav";
            else if (t.contains("flac")) ext = "flac";
            else if (t.contains("mp4") || t.contains("m4a")) ext = "m4a";
            else if (t.contains("aac")) ext = "aac";
            else if (t.contains("ogg") || t.contains("opus")) ext = "ogg";
            else ext = "mp3";
        }
        return "input." + ext;
    }

    // Progression continue sur toutes les étapes (séparation principale + affinages) : la barre ne repart plus de zéro
    private float pctBase = 0f, pctSpan = 100f;
    private String stepTag = "";

    private void setPct(float local) {
        sepPct = pctBase + pctSpan * local / 100f;
    }

    /** Une séparation MVSEP complète avec un modèle donné : envoi, attente, téléchargement des pistes. */
    private List<Stem> mvsepOnce(String token, File upload, String upName, String sepType, String opt1, String prefix, String title)
            throws Exception {
        String hash = null;
        int netTries = 0;
        // MVSEP n'accepte qu'un seul fichier en attente par compte : si une tâche précédente n'est pas
        // terminée, on patiente et on réessaie (jusqu'à ~10 min) au lieu d'échouer.
        for (int attempt = 0; hash == null; attempt++) {
            try {
                hash = MvsepClient.create(token, upload, sepType, opt1, upName);
            } catch (java.io.IOException e) {
                String m = String.valueOf(e.getMessage());
                if (m.contains("unprocessed file in queue") && attempt < 40) {
                    sepStatus = stepTag + "Une tâche précédente est encore en cours chez MVSEP, attente…"; postLive();
                    Thread.sleep(15000);
                } else if (MvsepClient.isNetworkError(e) && ++netTries < 4) {
                    // réseau instable : on réessaie l'envoi au lieu d'abandonner
                    sepStatus = stepTag + "Connexion instable, nouvel essai " + netTries + "/3"; postLive();
                    Thread.sleep(8000);
                } else {
                    throw e;
                }
            }
        }
        // on retient la tâche : si Android ferme l'application, la séparation reprend à la réouverture
        prefs.edit().putString("pending_hash", hash).putString("pending_title", title == null ? "" : title).apply();
        return mvsepFinish(hash, prefix);
    }

    /** Attente du résultat chez MVSEP puis téléchargement des pistes (aussi utilisé pour reprendre une tâche). */
    private List<Stem> mvsepFinish(String hash, String prefix) throws Exception {
        setPct(20f); sepStatus = stepTag + "En file d'attente chez MVSEP"; postLive();

        final int[] polls = {0};
        List<MvsepClient.Remote> files = MvsepClient.waitForResult(hash,
                new MvsepClient.Status() {
                    @Override public void onStatus(String st) {
                        polls[0]++;
                        setPct(20f + 65f * (1f - (float) Math.exp(-polls[0] / 60.0)));
                        sepStatus = stepTag + st;
                        postLive();
                    }
                });

        List<Stem> out = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            MvsepClient.Remote r = files.get(i);
            setPct(85f + 15f * i / files.size());
            sepStatus = stepTag + "Téléchargement : " + frName(r.name);
            postLive();
            File f = new File(getCacheDir(), prefix + i);
            MvsepClient.downloadWithRetry(r.url, f);
            Stem s = new Stem(frName(r.name), f);
            s.poly = guessPoly(r.name);
            String low = r.name.toLowerCase(Locale.ROOT);
            s.selected = defaultSelected(low);
            out.add(s);
        }
        prefs.edit().remove("pending_hash").remove("pending_title").apply();
        return out;
    }

    /** Reprend une séparation interrompue (application fermée par Android pendant l'attente). */
    private void resumePending() {
        final String hash = prefs.getString("pending_hash", "");
        if (hash.isEmpty() || busy) return;
        final String title = prefs.getString("pending_title", "");
        busy = true;
        sepRunning = true;
        sepPct = 20f;
        sepStatus = "Reprise de la séparation en cours chez MVSEP";
        render(false);
        keepAlive("Séparation en cours chez MVSEP");
        exec.execute(new Runnable() {
            @Override public void run() {
                try {
                    pctBase = 0f; pctSpan = 100f; stepTag = "";
                    List<Stem> fresh = mvsepFinish(hash, "stem_");
                    sepPct = 100f; sepStatus = "Terminé"; sepRunning = false;
                    finishSeparation(fresh, title, "Séparation reprise et terminée", false);
                } catch (Throwable e) {
                    sepRunning = false;
                    prefs.edit().remove("pending_hash").remove("pending_title").apply();
                    toastLater("Reprise impossible : " + MvsepClient.explain(e));
                    ui.post(new Runnable() { @Override public void run() { render(false); } });
                } finally {
                    sepRunning = false;
                    busy = false;
                    releaseKeepAlive();
                }
            }
        });
    }

    /** Nom d'instrument en français à partir du nom renvoyé par MVSEP. */
    private static String frName(String raw) {
        String l = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        if (l.contains("lead-guitar") || l.contains("lead guitar")) return "Guitare solo";
        if (l.contains("rhythm")) return "Guitare rythmique";
        if (l.contains("acoustic")) return "Guitare acoustique";
        if (l.contains("electric-guitar") || l.contains("electric guitar")) return "Guitare électrique";
        if (l.contains("guitar")) return "Guitare";
        if (l.contains("digital-piano")) return "Piano numérique";
        if (l.contains("piano")) return "Piano";
        if (l.contains("bass")) return "Basse";
        if (l.contains("drum")) return "Batterie";
        if (l.contains("lead") && l.contains("vocal")) return "Chant principal";
        if (l.contains("back") && l.contains("vocal")) return "Chœurs";
        if (l.contains("vocal")) return "Chant";
        if (l.contains("instrum")) return "Instrumental";
        if (l.contains("string")) return "Cordes";
        if (l.contains("wind")) return "Vents";
        if (l.contains("synth")) return "Synthé";
        if (l.contains("organ")) return "Orgue";
        if (l.contains("keys")) return "Claviers";
        if (l.contains("other")) return "Autres instruments";
        return raw == null || raw.isEmpty() ? "Piste" : raw.substring(0, 1).toUpperCase(Locale.ROOT) + raw.substring(1);
    }

    private void startSeparation() {
        if (busy) { toast("Une tâche est en cours"); return; }
        final String token = prefs.getString("token", "").trim();
        String st = prefs.getString("sep_type", "63").trim();
        final String sepType = st.isEmpty() ? "63" : st;
        final String opt1 = prefs.getString("opt1", "").trim();
        if (token.isEmpty()) { toast("Ajoutez d'abord votre clé API (Profil)"); select(3); return; }
        if (songUri == null) { toast("Choisissez d'abord un morceau"); return; }
        final Uri song = songUri;
        final String uploadName = uploadName(song);
        final String title = StemStore.titleOf(songName);

        busy = true;
        sepRunning = true;
        sepPct = 2f;
        sepStatus = "Préparation du fichier";
        render(false);
        keepAlive("Séparation en cours chez MVSEP");

        exec.execute(new Runnable() {
            @Override public void run() {
                try {
                    // Même morceau déjà téléchargé dans Separonsta : on relit les pistes au lieu de les séparer
                    List<StemStore.Entry> saved = StemStore.list(getApplicationContext(), title);
                    if (!saved.isEmpty()) {
                        sepStatus = "Pistes retrouvées dans Separonsta"; sepPct = 10f; postLive();
                        List<Stem> found = readSavedStems(title);
                        sepPct = 100f; sepStatus = "Terminé"; sepRunning = false;
                        finishSeparation(found, title, "Pistes retrouvées dans Separonsta : pas de nouvelle séparation", true);
                        return;
                    }

                    long needBytes = 0;
                    try {
                        android.content.res.AssetFileDescriptor afd = getContentResolver().openAssetFileDescriptor(song, "r");
                        if (afd != null) { needBytes = Math.max(0, afd.getLength()); afd.close(); }
                    } catch (Exception ignored) { }
                    long free = getCacheDir().getUsableSpace();
                    if (needBytes > 0 && free < needBytes * 4 + 150L * 1024 * 1024) {
                        throw new Exception("plus assez de place sur le téléphone (" + (free / (1024 * 1024)) + " Mo libres) : libérez de l'espace");
                    }
                    File in = copyToCache(song, "input_song");

                    // MVSEP refuse tout ce qui n'est pas un vrai fichier audio : on vérifie le format réel
                    File upload = in;
                    String upName;
                    String ext = AudioDecoder.sniffExt(in);
                    if (ext == null || ext.equals("aac")) {
                        sepPct = 4f; sepStatus = "Conversion du fichier en WAV"; postLive();
                        upload = new File(getCacheDir(), "input_song.wav");
                        try {
                            AudioDecoder.toWav(in, upload);
                        } catch (Exception conv) {
                            throw new Exception("Ce fichier n'est pas un audio lisible (" + conv.getMessage() + ")");
                        }
                        upName = "input.wav";
                    } else {
                        upName = "input." + ext;
                    }

                    // Un seul modèle MVSEP (celui des réglages) : une seule tâche envoyée, pas d'enchaînement
                    pctBase = 0f;
                    pctSpan = 100f;
                    stepTag = "";
                    setPct(8f);
                    sepStatus = "Envoi à MVSEP";
                    postLive();
                    List<Stem> fresh;
                    try {
                        fresh = mvsepOnce(token, upload, upName, sepType, opt1, "stem_", title);
                    } catch (Throwable mvsepFail) {
                        String raw = String.valueOf(mvsepFail.getMessage());
                        boolean lost = raw.contains("a échoué") || raw.contains("not_found") || raw.contains("délai dépassé")
                                || raw.contains("aucune piste");
                        boolean kept = !lost && !prefs.getString("pending_hash", "").isEmpty();
                        if (!kept) prefs.edit().remove("pending_hash").remove("pending_title").apply();
                        throw new Exception("Séparation impossible : " + MvsepClient.explain(mvsepFail)
                                + (kept ? ". La tâche continue chez MVSEP : rouvrez l'application pour la récupérer." : ""));
                    }
                    sepPct = 100f;
                    sepStatus = "Terminé";
                    sepRunning = false;
                    finishSeparation(fresh, title, "Séparation terminée", false);
                } catch (Throwable e) {
                    sepRunning = false;
                    toastLater("Erreur : " + e.getMessage());
                    ui.post(new Runnable() {
                        @Override public void run() { render(false); }
                    });
                } finally {
                    sepRunning = false;
                    busy = false;
                    releaseKeepAlive();
                }
            }
        });
    }

    private void finishSeparation(final List<Stem> result, final String title, final String message, final boolean alreadySaved) {
        ui.post(new Runnable() {
            @Override public void run() {
                stopPlayback();
                stems.clear();
                stems.addAll(result);
                stemsTitle = title;
                savedOnce = false;
                stemsSaved = alreadySaved;
                seenDone.clear();
                segment = 0;
                prefs.edit().putInt("sep_count", prefs.getInt("sep_count", 0) + 1).apply();
                render(false);
                toast(message);
                // enregistrement automatique dans Musique/Separonsta : le morceau reste utilisable hors ligne
                if (!alreadySaved && !title.isEmpty()) downloadStems(true);
                autoAnalyzeMissing(0);
                autoLyrics();
            }
        });
    }

    /**
     * Analyse automatique des pistes sans notes (la détection se fait sur le téléphone : aucune connexion
     * nécessaire). Une fois fait, tout est enregistré : le morceau est prêt à lire et jouer hors ligne.
     */
    private void autoAnalyzeMissing(final int tries) {
        boolean need = false;
        for (Stem x : stems) if (x.selected && x.notes == null && x.file != null && x.file.exists()) need = true;
        if (!need) return;
        if (busy) { // la séparation termine tout juste : on réessaie dans un instant
            if (tries < 20) {
                ui.postDelayed(new Runnable() {
                    @Override public void run() { autoAnalyzeMissing(tries + 1); }
                }, 500);
            }
            return;
        }
        startTranscription(true);
    }

    // ============================================================ téléchargement dans Separonsta
    /** Enregistre chaque piste en MP3 : Musique/Separonsta/<titre>/<instrument>/<instrument>.mp3 */
    private void downloadStems() { downloadStems(false); }

    private void downloadStems(final boolean auto) {
        if (stems.isEmpty() || saving) return;
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingAfterPerm = new Runnable() {
                @Override public void run() { downloadStems(auto); }
            };
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_PERM);
            return;
        }
        final String title = !stemsTitle.isEmpty() ? stemsTitle
                : (songName.isEmpty() ? "Morceau importé" : StemStore.titleOf(songName));
        final List<Stem> todo = new ArrayList<>();
        for (Stem x : stems) {
            if (x.file != null && x.file.exists() && !x.name.equals("Morceau complet")) todo.add(x);
        }
        if (todo.isEmpty()) { if (!auto) toast("Aucune piste à enregistrer"); return; }
        saving = true;
        render(false);
        toast((auto ? "Enregistrement automatique de " : "Enregistrement de ") + todo.size() + " piste(s)…");
        new Thread(new Runnable() {
            @Override public void run() {
                int ok = 0;
                String err = "";
                Set<String> used = new HashSet<>();
                for (Stem x : todo) {
                    String inst = StemStore.safe(x.name);
                    String base = inst;
                    for (int k = 2; used.contains(inst.toLowerCase(Locale.ROOT)); k++) inst = base + " " + k;
                    used.add(inst.toLowerCase(Locale.ROOT));
                    try {
                        StemStore.save(getApplicationContext(), title, inst, x.file);
                        ok++;
                    } catch (Throwable e) {
                        err = String.valueOf(e.getMessage());
                    }
                }
                saving = false;
                if (ok == todo.size()) stemsSaved = true;
                toastLater(ok == todo.size()
                        ? ok + " piste(s) enregistrée(s) dans Musique/" + StemStore.ROOT + "/" + title + " · utilisable hors ligne"
                        : ok + "/" + todo.size() + " enregistrée(s). Erreur : " + err);
                ui.post(new Runnable() {
                    @Override public void run() { render(false); }
                });
                refreshSavedSongs();
            }
        }).start();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == REQ_MEDIA) {
            refreshSavedSongs(); // l'accès à la musique vient peut-être d'être accordé
            return;
        }
        if (code != REQ_PERM) return;
        Runnable r = pendingAfterPerm;
        pendingAfterPerm = null;
        if (res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (r != null) r.run();
        } else {
            toast("Autorisation refusée : impossible d'enregistrer sur le téléphone");
        }
    }

    // ============================================================ transcription
    private void startTranscription() { startTranscription(false); }

    /**
     * onlyMissing = true : analyse automatique, seulement les pistes cochées qui n'ont pas encore de notes
     * (celles déjà analysées et enregistrées sont gardées telles quelles).
     */
    private void startTranscription(boolean onlyMissing) {
        if (busy) { if (!onlyMissing) toast("Une tâche est en cours"); return; }
        final List<Stem> chosen = new ArrayList<>();
        for (Stem s : stems) {
            if (!s.selected) continue;
            if (onlyMissing && s.notes != null) continue;
            s.notes = null;
            s.pct = 0f;
            chosen.add(s);
        }
        if (chosen.isEmpty()) { if (!onlyMissing) toast("Cochez au moins une piste"); return; }

        busy = true;
        anaRunning = true;
        anaPct = 0f;
        anaStatus = "Décodage";
        render(false);
        keepAlive("Analyse des pistes en cours");

        exec.execute(new Runnable() {
            @Override public void run() {
                try {
                    final int n = chosen.size();
                    int total = 0;
                    for (int i = 0; i < n; i++) {
                        final int idx = i;
                        final Stem s = chosen.get(i);
                        anaStatus = s.name + " (" + (i + 1) + "/" + n + ")";
                        postLive();
                        float[] pcm = AudioDecoder.decodeMono(s.file, PitchTranscriber.SAMPLE_RATE);
                        PitchTranscriber.Progress p = new PitchTranscriber.Progress() {
                            @Override public void onProgress(int pct) {
                                s.pct = pct / 100f;
                                anaPct = (idx + pct / 100f) / n;
                                postLive();
                            }
                        };
                        List<PitchTranscriber.Note> res = null;
                        if (isDrums(s)) {
                            // batterie : on détecte les coups (grosse caisse, caisse claire, charleston…), pas des hauteurs
                            res = DrumTranscriber.transcribe(pcm, PitchTranscriber.SAMPLE_RATE, p);
                            s.engine = "détection des coups (batterie + Touba)";
                        } else if (isBass(s)) {
                            // basse : détection dédiée (graves seulement, filtrée) pour ne plus faire d'erreurs
                            res = PitchTranscriber.transcribeBass(pcm, PitchTranscriber.SAMPLE_RATE, p);
                            s.engine = "détection de basse (graves filtrés)";
                        } else {
                            try {
                                res = BasicPitchTranscriber.transcribe(getApplicationContext(), pcm, s.poly, p);
                                s.engine = "Basic Pitch (IA)";
                            } catch (Throwable bpFail) {
                                res = null; // la détection intégrée prend le relais
                            }
                        }
                        if (res == null) {
                            s.pct = 0f;
                            res = s.poly
                                    ? PitchTranscriber.transcribePoly(pcm, PitchTranscriber.SAMPLE_RATE, p)
                                    : PitchTranscriber.transcribeMono(pcm, PitchTranscriber.SAMPLE_RATE, p);
                            s.engine = "détection intégrée";
                            if (s.poly && res.size() < 8) {
                                // le mode polyphonique ne trouve presque rien : on essaie la mélodie seule
                                List<PitchTranscriber.Note> mono =
                                        PitchTranscriber.transcribeMono(pcm, PitchTranscriber.SAMPLE_RATE, p);
                                if (mono.size() > res.size()) {
                                    res = mono;
                                    s.engine = "détection intégrée (mélodie)";
                                }
                            }
                        }
                        s.notes = res;
                        s.pct = 1f;
                        total += res.size();
                        saveOneAnalysis(s); // enregistrée tout de suite : une piste qui plante plus loin ne fait rien perdre
                    }
                    anaPct = 1f;
                    anaStatus = "Terminé";
                    anaRunning = false;
                    autoSaveAnalysis();
                    final int added = total;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            prefs.edit().putInt("notes_total", prefs.getInt("notes_total", 0) + added).apply();
                            segment = 1;
                            tab = 1;
                            render(true);
                            toast("Analyse terminée : " + added + " notes");
                        }
                    });
                } catch (Throwable e) {
                    anaRunning = false;
                    toastLater("Erreur : " + e.getMessage());
                    ui.post(new Runnable() {
                        @Override public void run() { render(false); }
                    });
                } finally {
                    anaRunning = false;
                    busy = false;
                    releaseKeepAlive();
                }
            }
        });
    }

    /** Enregistre automatiquement les notes de chaque piste analysée : le morceau se rouvre ensuite hors ligne. */
    /** Titre sous lequel l'analyse est rangée (même règle que l'enregistrement des pistes audio). */
    private String analysisTitle() {
        if (!stemsTitle.isEmpty()) return stemsTitle;
        return songName == null || songName.isEmpty() ? "Morceau importé" : StemStore.titleOf(songName);
    }

    /** Enregistre l'analyse d'une piste ; renvoie null si tout va bien, sinon le message d'erreur. */
    private String saveOneAnalysis(Stem x) {
        if (x == null || x.notes == null) return null;
        try {
            NoteStore.saveNotes(getApplicationContext(), analysisTitle(), x.name, x.notes, x.engine);
            return null;
        } catch (Throwable t) {
            return String.valueOf(t.getMessage());
        }
    }

    private void autoSaveAnalysis() {
        final String title = analysisTitle();
        int ok = 0, total = 0;
        String err = null;
        for (Stem x : new ArrayList<>(stems)) {
            if (x.notes == null) continue;
            total++;
            String e = saveOneAnalysis(x);
            if (e == null) ok++; else err = e;
        }
        if (total == 0) return;
        if (ok == total) {
            toastLater("Analyse enregistrée (" + ok + " piste(s)) : « " + title + " » reste utilisable hors ligne");
        } else {
            toastLater("Analyse enregistrée pour " + ok + "/" + total + " piste(s). Erreur : " + err);
        }
        refreshSavedSongs();
    }

    // ============================================================ aides
    private LinearLayout vbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private void toastLater(final String s) {
        ui.post(new Runnable() {
            @Override public void run() { toast(s); }
        });
    }
}
