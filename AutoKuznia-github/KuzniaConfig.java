package pl.creators.autokuznia;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

/** Prosty config w config/autokuznia.properties. */
public final class KuzniaConfig {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("autokuznia.properties");

    /** Czy mod jest włączony. */
    public static boolean enabled = true;
    /** Dolicza ping z listy graczy do wyprzedzenia. */
    public static boolean autoPing = true;
    /** Dodatkowe wyprzedzenie w ms (czas na tick serwera itp.). Ujemne = później. */
    public static int extraLeadMs = 25;
    /** Tolerancja trafienia w pikselach GUI (dla wolnego wskaźnika). */
    public static float tolerancePx = 3.0f;
    /** Przesunięcie celu względem środka paska (px GUI), gdyby środek był minimalnie obok. */
    public static float targetOffsetPx = 0.0f;
    /** true = szuka paska kuźni cały czas, bez klikania przedmiotu. */
    public static boolean alwaysOn = false;
    /** Ile sekund po kliknięciu przedmiotu bot czeka na pasek kuźni. */
    public static int armSeconds = 60;
    /** Pokazuje mały podgląd stanu na ekranie. */
    public static boolean showHud = false;

    private KuzniaConfig() {}

    public static void load() {
        if (!Files.exists(FILE)) { save(); return; }
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(FILE)) {
            p.load(r);
            enabled = Boolean.parseBoolean(p.getProperty("enabled", "true"));
            autoPing = Boolean.parseBoolean(p.getProperty("autoPing", "true"));
            extraLeadMs = Integer.parseInt(p.getProperty("extraLeadMs", "25").trim());
            tolerancePx = Float.parseFloat(p.getProperty("tolerancePx", "3").trim());
            targetOffsetPx = Float.parseFloat(p.getProperty("targetOffsetPx", "0").trim());
            alwaysOn = Boolean.parseBoolean(p.getProperty("alwaysOn", "false"));
            armSeconds = Integer.parseInt(p.getProperty("armSeconds", "60").trim());
            showHud = Boolean.parseBoolean(p.getProperty("showHud", "false"));
        } catch (Exception e) {
            AutoKuzniaClient.LOGGER.warn("[AutoKuznia] Nie udało się wczytać configu, używam domyślnych", e);
        }
    }

    public static void save() {
        Properties p = new Properties();
        p.setProperty("enabled", String.valueOf(enabled));
        p.setProperty("autoPing", String.valueOf(autoPing));
        p.setProperty("extraLeadMs", String.valueOf(extraLeadMs));
        p.setProperty("tolerancePx", String.valueOf(tolerancePx));
        p.setProperty("targetOffsetPx", String.valueOf(targetOffsetPx));
        p.setProperty("alwaysOn", String.valueOf(alwaysOn));
        p.setProperty("armSeconds", String.valueOf(armSeconds));
        p.setProperty("showHud", String.valueOf(showHud));
        try {
            Files.createDirectories(FILE.getParent());
            try (Writer w = Files.newBufferedWriter(FILE)) {
                p.store(w, "AutoKuznia by CreatorS");
            }
        } catch (Exception e) {
            AutoKuzniaClient.LOGGER.warn("[AutoKuznia] Nie udało się zapisać configu", e);
        }
    }
}
