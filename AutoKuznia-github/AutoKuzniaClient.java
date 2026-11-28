package pl.creators.autokuznia;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.hud.ClientBossBar;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.creators.autokuznia.mixin.BossBarHudAccessor;
import pl.creators.autokuznia.mixin.InGameHudAccessor;

/**
 * AutoKuźnia – CreatorS.
 * Po kliknięciu przedmiotu do kucia bot przejmuje kontrolę: wykrywa pasek Kuźni na ekranie
 * i wciska SPACJĘ (zatrzymuje wskaźnik) dokładnie wtedy, gdy wskaźnik będzie na środku.
 */
public class AutoKuzniaClient implements ClientModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("AutoKuznia");
    public static final PixelTracker PIXELS = new PixelTracker();

    private static final float TICK_MS = 50f;
    private static final String[] ITEM_WORDS = {"ZMIANK", "KOWAL", "WYKU", "SPACJ", "WSKAZNIK", "KUZNI"};
    private static final String[] SCREEN_WORDS = {"ULEPSZ", "KOWAL", "KUZNI"};

    private static KeyBinding toggleKey;
    private static KeyBinding hudKey;

    private static long armedUntilNs = 0L;
    private static boolean wasActive = false;

    private boolean releasePending = false;
    private long cooldownUntilNs = 0L;
    private int hits = 0;

    @Override
    public void onInitializeClient() {
        KuzniaConfig.load();

        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autokuznia.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "category.autokuznia"));
        hudKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autokuznia.hud", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, "category.autokuznia"));

        ClientTickEvents.START_CLIENT_TICK.register(this::onTickStart);
        ClientPlayConnectionEvents.JOIN.register((h, s, mc) -> { PIXELS.reset(); armedUntilNs = 0L; });
        ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> { PIXELS.reset(); armedUntilNs = 0L; });

        HudRenderCallback.EVENT.register((ctx, tickCounter) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.player == null) return;
            if (KuzniaConfig.showHud) {
                int y = 4;
                for (String line : hudLines(mc)) {
                    ctx.drawTextWithShadow(mc.textRenderer, line, 4, y, 0xFFFFFF);
                    y += 10;
                }
            } else if (isArmed()) {
                ctx.drawTextWithShadow(mc.textRenderer, "§6AutoKuźnia §aaktywna", 4, 4, 0xFFFFFF);
            }
        });

        registerCommands();
        LOGGER.info("[AutoKuznia] Załadowano (CreatorS)");
    }

    // -------------------------------------------------------------------------------------
    // Uzbrajanie
    // -------------------------------------------------------------------------------------

    /** Czy tracker pikseli ma szukać paska. */
    public static boolean shouldScan() {
        return KuzniaConfig.enabled && (KuzniaConfig.alwaysOn || isArmed());
    }

    private static boolean isArmed() {
        return System.nanoTime() < armedUntilNs;
    }

    private static void arm(long ns) {
        armedUntilNs = Math.max(armedUntilNs, System.nanoTime() + ns);
    }

    /** Wołane przy każdym kliknięciu w slot w GUI (mixin). */
    public static void onSlotClick(PlayerEntity player, int slotId) {
        if (!KuzniaConfig.enabled || player == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        boolean match = false;
        try {
            ScreenHandler handler = player.currentScreenHandler;
            if (handler != null && slotId >= 0 && slotId < handler.slots.size()) {
                match = itemMatches(handler.getSlot(slotId).getStack());
            }
            if (!match && mc.currentScreen != null) {
                match = containsAny(normalize(mc.currentScreen.getTitle().getString()), SCREEN_WORDS);
            }
        } catch (Throwable t) {
            LOGGER.warn("[AutoKuznia] Błąd przy sprawdzaniu klikniętego slotu", t);
        }
        if (match) {
            boolean before = isArmed();
            arm(KuzniaConfig.armSeconds * 1_000_000_000L);
            if (!before) msg(mc, "§aBot przejmuje kontrolę – czekam na pasek kuźni");
        }
    }

    private static boolean itemMatches(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        StringBuilder sb = new StringBuilder(stack.getName().getString());
        LoreComponent lore = stack.get(DataComponentTypes.LORE);
        if (lore != null) for (Text line : lore.lines()) sb.append(' ').append(line.getString());
        return containsAny(normalize(sb.toString()), ITEM_WORDS);
    }

    /** Napis "KUŹNIA" / "UDERZ W ŚRODEK" w bossbarach, actionbarze lub tytule też uzbraja bota. */
    private static boolean kuzniaTextVisible(MinecraftClient mc) {
        InGameHud hud = mc.inGameHud;
        if (hud == null) return false;
        StringBuilder sb = new StringBuilder();
        Map<UUID, ClientBossBar> bars = ((BossBarHudAccessor) hud.getBossBarHud()).autokuznia$getBossBars();
        for (ClientBossBar bar : bars.values()) sb.append(bar.getName().getString()).append(' ');
        InGameHudAccessor acc = (InGameHudAccessor) hud;
        if (acc.autokuznia$getOverlayRemaining() > 0 && acc.autokuznia$getOverlayMessage() != null)
            sb.append(acc.autokuznia$getOverlayMessage().getString()).append(' ');
        if (acc.autokuznia$getTitleRemainTicks() > 0) {
            if (acc.autokuznia$getTitle() != null) sb.append(acc.autokuznia$getTitle().getString()).append(' ');
            if (acc.autokuznia$getSubtitle() != null) sb.append(acc.autokuznia$getSubtitle().getString());
        }
        String n = normalize(sb.toString());
        return n.contains("KUZNIA") || n.contains("UDERZ W SRODEK") || n.contains("UDERZ W SRODKU");
    }

    static String normalize(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        n = n.replace('ł', 'l').replace('Ł', 'L');
        return n.toUpperCase(Locale.ROOT);
    }

    private static boolean containsAny(String s, String[] words) {
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }

    // -------------------------------------------------------------------------------------
    // Tick – decyzja o wciśnięciu spacji
    // -------------------------------------------------------------------------------------

    private void onTickStart(MinecraftClient mc) {
        if (releasePending) {
            mc.options.jumpKey.setPressed(isJumpPhysicallyDown(mc));
            releasePending = false;
        }

        while (toggleKey.wasPressed()) {
            KuzniaConfig.enabled = !KuzniaConfig.enabled;
            KuzniaConfig.save();
            if (!KuzniaConfig.enabled) armedUntilNs = 0L;
            msg(mc, KuzniaConfig.enabled ? "§aAutoKuźnia WŁĄCZONA (kliknij przedmiot do kucia)" : "§cAutoKuźnia WYŁĄCZONA");
        }
        while (hudKey.wasPressed()) {
            KuzniaConfig.showHud = !KuzniaConfig.showHud;
            KuzniaConfig.save();
        }

        if (!KuzniaConfig.enabled || mc.player == null) return;

        long now = System.nanoTime();
        if (kuzniaTextVisible(mc)) arm(10_000_000_000L);
        // dopóki pasek jest widoczny, bot zostaje aktywny (wszystkie 5 rund)
        if (PIXELS.panelFound() && now - PIXELS.panelSeenNs() < 1_000_000_000L) arm(10_000_000_000L);

        boolean active = shouldScan();
        if (wasActive && !active && !KuzniaConfig.alwaysOn) msg(mc, "§7Bot oddał kontrolę");
        wasActive = active;
        if (!active) return;

        if (mc.currentScreen != null) return;
        if (!PIXELS.pointerVisible() || !PIXELS.velValid()) return;
        if (now < cooldownUntilNs) return;
        float sinceChange = (now - PIXELS.lastChangeNs()) / 1_000_000f;
        if (sinceChange > 200f) return; // wskaźnik stoi

        float lead = leadMs(mc);
        float ePrev = Math.abs(PIXELS.predict(now, lead - TICK_MS));
        float eNow = Math.abs(PIXELS.predict(now, lead));
        float eNext = Math.abs(PIXELS.predict(now, lead + TICK_MS));
        float scale = PixelTracker.guiScale();
        float maxErr = Math.max(KuzniaConfig.tolerancePx * scale, Math.abs(PIXELS.vel()) * TICK_MS / 2f + 1f);

        if (eNow <= eNext && eNow <= ePrev && eNow <= maxErr) {
            mc.options.jumpKey.setPressed(true);
            releasePending = true;
            cooldownUntilNs = now + 400_000_000L;
            hits++;
            LOGGER.info("[AutoKuznia] SPACJA: błąd {} px, v={} px/ms, wyprzedzenie {} ms",
                    String.format(Locale.ROOT, "%.1f", eNow), String.format(Locale.ROOT, "%.3f", PIXELS.vel()), (int) lead);
        }
    }

    private static float leadMs(MinecraftClient mc) {
        return (KuzniaConfig.autoPing ? ping(mc) : 0) + KuzniaConfig.extraLeadMs;
    }

    private static int ping(MinecraftClient mc) {
        if (mc.getNetworkHandler() == null || mc.player == null) return 0;
        PlayerListEntry e = mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
        return e == null ? 0 : Math.max(0, e.getLatency());
    }

    private static boolean isJumpPhysicallyDown(MinecraftClient mc) {
        InputUtil.Key key = KeyBindingHelper.getBoundKeyOf(mc.options.jumpKey);
        if (key.getCategory() != InputUtil.Type.KEYSYM || key.getCode() < 0) return false;
        return InputUtil.isKeyPressed(mc.getWindow().getHandle(), key.getCode());
    }

    // -------------------------------------------------------------------------------------

    private List<String> hudLines(MinecraftClient mc) {
        String state = !KuzniaConfig.enabled ? "§cOFF" : (shouldScan() ? "§aAKTYWNY" : "§eczeka na kliknięcie");
        String ptr = PIXELS.pointerVisible()
                ? String.format(Locale.ROOT, "§f%.0f px, v=%.3f%s", PIXELS.lastErr(), PIXELS.vel(), PIXELS.velValid() ? "" : " §7(stoi)")
                : "§7brak";
        return List.of(
                "§6AutoKuźnia " + state + " §7| kliknięć: §f" + hits,
                "§7pasek: §f" + PIXELS.panelInfo(),
                "§7wskaźnik: " + ptr,
                "§7ping: §f" + ping(mc) + " ms §7+ " + KuzniaConfig.extraLeadMs + " ms");
    }

    private static void msg(MinecraftClient mc, String s) {
        if (mc.inGameHud != null) mc.inGameHud.getChatHud().addMessage(Text.literal("§6[AutoKuźnia] §r" + s));
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommandManager.literal("kuznia")
                        .executes(c -> { status(c.getSource().getClient()); return 1; })
                        .then(ClientCommandManager.literal("on").executes(c -> {
                            KuzniaConfig.enabled = true; KuzniaConfig.save();
                            msg(c.getSource().getClient(), "§aWłączona"); return 1; }))
                        .then(ClientCommandManager.literal("off").executes(c -> {
                            KuzniaConfig.enabled = false; KuzniaConfig.save(); armedUntilNs = 0L;
                            msg(c.getSource().getClient(), "§cWyłączona"); return 1; }))
                        .then(ClientCommandManager.literal("start").executes(c -> {
                            arm(KuzniaConfig.armSeconds * 1_000_000_000L);
                            msg(c.getSource().getClient(), "§aBot aktywny na " + KuzniaConfig.armSeconds + " s"); return 1; }))
                        .then(ClientCommandManager.literal("hud").executes(c -> {
                            KuzniaConfig.showHud = !KuzniaConfig.showHud; KuzniaConfig.save(); return 1; }))
                        .then(ClientCommandManager.literal("zawsze")
                                .then(ClientCommandManager.argument("wl", BoolArgumentType.bool()).executes(c -> {
                                    KuzniaConfig.alwaysOn = BoolArgumentType.getBool(c, "wl"); KuzniaConfig.save();
                                    msg(c.getSource().getClient(), "Zawsze aktywny: §f" + KuzniaConfig.alwaysOn); return 1; })))
                        .then(ClientCommandManager.literal("lead")
                                .then(ClientCommandManager.argument("ms", IntegerArgumentType.integer(-500, 1000)).executes(c -> {
                                    KuzniaConfig.extraLeadMs = IntegerArgumentType.getInteger(c, "ms"); KuzniaConfig.save();
                                    msg(c.getSource().getClient(), "Dodatkowe wyprzedzenie: §f" + KuzniaConfig.extraLeadMs + " ms"); return 1; })))
                        .then(ClientCommandManager.literal("tol")
                                .then(ClientCommandManager.argument("px", FloatArgumentType.floatArg(0f, 50f)).executes(c -> {
                                    KuzniaConfig.tolerancePx = FloatArgumentType.getFloat(c, "px"); KuzniaConfig.save();
                                    msg(c.getSource().getClient(), "Tolerancja: §f" + KuzniaConfig.tolerancePx + " px"); return 1; })))
                        .then(ClientCommandManager.literal("offset")
                                .then(ClientCommandManager.argument("px", FloatArgumentType.floatArg(-100f, 100f)).executes(c -> {
                                    KuzniaConfig.targetOffsetPx = FloatArgumentType.getFloat(c, "px"); KuzniaConfig.save();
                                    msg(c.getSource().getClient(), "Przesunięcie celu: §f" + KuzniaConfig.targetOffsetPx + " px"); return 1; })))
                        .then(ClientCommandManager.literal("ping")
                                .then(ClientCommandManager.argument("auto", BoolArgumentType.bool()).executes(c -> {
                                    KuzniaConfig.autoPing = BoolArgumentType.getBool(c, "auto"); KuzniaConfig.save();
                                    msg(c.getSource().getClient(), "Auto ping: §f" + KuzniaConfig.autoPing); return 1; })))
        ));
    }

    private void status(MinecraftClient mc) {
        msg(mc, (KuzniaConfig.enabled ? "§aON" : "§cOFF") + " §7| lead +" + KuzniaConfig.extraLeadMs
                + " ms | tol " + KuzniaConfig.tolerancePx + " | offset " + KuzniaConfig.targetOffsetPx
                + " | pasek: " + PIXELS.panelInfo());
        msg(mc, "§7Komendy: /kuznia on|off|start|hud|zawsze <true/false>|lead <ms>|tol <px>|offset <px>|ping <true/false>");
    }
}
