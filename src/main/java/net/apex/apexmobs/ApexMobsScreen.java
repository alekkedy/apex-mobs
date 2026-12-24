package net.apex.apexmobs;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;

import java.util.function.Supplier;

public class ApexMobsScreen extends Screen {
    /** Vuruş aralıkları (saniye, min-max). */
    public static final double[] WALK_DELAYS = {4.0, 12.0};
    private static final double[] WALK = {0, 0.5, 0.7, 1.0};
    public static final double[][] INTERVALS = {{1.0, 2.0}, {2.0, 3.0}, {2.5, 4.0}, {3.0, 5.0}};

    private static final int[] THRESHOLDS = {5, 10, 20, 30};
    private static final int[] HUNGER = {0, 6, 10, 14, 18};
    private static final int[] RADIUS = {0, 8, 16, 32};
    private static final int[] HEARTS = {0, 3, 5, 7};
    private static final int[] XP = {0, 10, 30, 50, 100};
    private static final int[] SELL_EVERY = {0, 5, 10, 20, 30};
    private static final int[] MOBS = {0, 100, 250, 500, 1000, 2000};

    private final Screen parent;
    private final int page; // 0 = ayarlar, 1 = moblar

    public ApexMobsScreen(Screen parent) {
        this(parent, 0);
    }

    public ApexMobsScreen(Screen parent, int page) {
        super(Component.literal("Apex Mobs"));
        this.parent = parent;
        this.page = page;
    }

    private void goTo(int newPage) {
        ApexMobsConfig.save();
        if (minecraft != null) minecraft.setScreen(new ApexMobsScreen(parent, newPage));
    }

    @Override
    protected void init() {
        if (page == 0) initSettings();
        else if (page == 1) initMobs();
        else initSell();
    }

    // ---------------- Ayarlar sayfası ----------------
    private void initSettings() {
        ApexMobsConfig c = ApexMobsConfig.get();
        int w = 155, gap = 22, y0 = 28;
        int lx = width / 2 - w - 4, rx = width / 2 + 4;

        int y = y0;
        cycle(lx, y, w, () -> "Dönüş: " + (c.rotationMode == ApexMobsConfig.RotationMode.CLOCKWISE ? "Saat yönü" : "En yakın"),
                () -> c.rotationMode = c.rotationMode == ApexMobsConfig.RotationMode.CLOCKWISE
                        ? ApexMobsConfig.RotationMode.NEAREST : ApexMobsConfig.RotationMode.CLOCKWISE);
        y += gap;
        cycle(lx, y, w, () -> "Havadakileri atla: " + onOff(c.skipAirborne), () -> c.skipAirborne = !c.skipAirborne);
        y += gap;
        cycle(lx, y, w, () -> {
                    double[] iv = INTERVALS[c.hitIntervalIndex];
                    return "Vuruş aralığı: " + iv[0] + "-" + iv[1] + " sn";
                }, () -> c.hitIntervalIndex = (c.hitIntervalIndex + 1) % INTERVALS.length);
        y += gap;
        cycle(lx, y, w, () -> "Kılıç eşiği: %" + c.swordThreshold, () -> c.swordThreshold = next(THRESHOLDS, c.swordThreshold));
        y += gap;
        cycle(lx, y, w, () -> "Kırılana kadar vur: " + onOff(c.hitUntilBreak), () -> c.hitUntilBreak = !c.hitUntilBreak);
        y += gap;
        cycle(lx, y, w, () -> "Yedek kılıç: " + onOff(c.backupSword), () -> c.backupSword = !c.backupSword);
        y += gap;
        cycle(lx, y, w, () -> "Yemek: " + (c.eatHunger == 0 ? "Kapalı" : "açlık < " + c.eatHunger),
                () -> c.eatHunger = next(HUNGER, c.eatHunger));
        y += gap;
        cycle(lx, y, w, () -> "Yürüme: " + walkLabel(c.walkRadius), () -> c.walkRadius = nextD(WALK, c.walkRadius));

        y = y0;
        cycle(rx, y, w, () -> "Yakında oyuncu: " + (c.playerRadius == 0 ? "Kapalı" : c.playerRadius + " blok"),
                () -> c.playerRadius = next(RADIUS, c.playerRadius));
        y += gap;
        cycle(rx, y, w, () -> "Oyuncu gelince: " + (c.playerAction == ApexMobsConfig.PlayerAction.PAUSE ? "Dur" : "Oyundan çık"),
                () -> c.playerAction = c.playerAction == ApexMobsConfig.PlayerAction.PAUSE
                        ? ApexMobsConfig.PlayerAction.DISCONNECT : ApexMobsConfig.PlayerAction.PAUSE);
        y += gap;
        cycle(rx, y, w, () -> "Can azalınca dur: " + (c.stopHealthHearts == 0 ? "Kapalı" : c.stopHealthHearts + " kalp"),
                () -> c.stopHealthHearts = next(HEARTS, c.stopHealthHearts));
        y += gap;
        cycle(rx, y, w, () -> "Envanter dolunca dur: " + onOff(c.stopWhenInventoryFull),
                () -> c.stopWhenInventoryFull = !c.stopWhenInventoryFull);
        y += gap;
        cycle(rx, y, w, () -> "XP hedefi: " + (c.xpLevelTarget == 0 ? "Kapalı" : c.xpLevelTarget + " seviye"),
                () -> c.xpLevelTarget = next(XP, c.xpLevelTarget));
        y += gap;
        cycle(rx, y, w, () -> "Mob hedefi: " + (c.mobKillTarget == 0 ? "Kapalı" : String.valueOf(c.mobKillTarget)),
                () -> c.mobKillTarget = next(MOBS, c.mobKillTarget));
        y += gap;
        cycle(rx, y, w, () -> "Ekran yazısı: " + onOff(c.hud), () -> c.hud = !c.hud);
        y += gap;
        cycle(rx, y, w, () -> "Ses: " + onOff(c.sound), () -> c.sound = !c.sound);

        int by = y0 + gap * 8 + 4;
        int bw3 = (w * 2 + 8 - 8) / 3;
        addRenderableWidget(Button.builder(Component.literal("Moblar >"), b -> goTo(1))
                .bounds(lx, by, bw3, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Satış >"), b -> goTo(2))
                .bounds(lx + bw3 + 4, by, bw3, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Bitti"), b -> onClose())
                .bounds(lx + (bw3 + 4) * 2, by, bw3, 20).build());
    }

    // ---------------- Moblar sayfası ----------------
    private void initMobs() {
        ApexMobsConfig c = ApexMobsConfig.get();
        int cols = 4, w = 104, h = 16, gapY = 18, gapX = 4;
        int total = cols * w + (cols - 1) * gapX;
        int x0 = width / 2 - total / 2, y0 = 26;

        for (int i = 0; i < ApexMobsConfig.ALL_MOBS.size(); i++) {
            String id = ApexMobsConfig.ALL_MOBS.get(i);
            int x = x0 + (i % cols) * (w + gapX);
            int y = y0 + (i / cols) * gapY;
            addRenderableWidget(Button.builder(mobLabel(id, c), b -> {
                if (!c.enabledMobs.remove(id)) c.enabledMobs.add(id);
                b.setMessage(mobLabel(id, c));
            }).bounds(x, y, w, h).build());
        }

        int by = y0 + 10 * gapY + 6;
        int bw = 80;
        int bx = width / 2 - (bw * 4 + 12) / 2;
        addRenderableWidget(Button.builder(Component.literal("Hepsini aç"), b -> {
            c.enabledMobs.addAll(ApexMobsConfig.ALL_MOBS); goTo(1);
        }).bounds(bx, by, bw, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Hepsini kapat"), b -> {
            c.enabledMobs.clear(); goTo(1);
        }).bounds(bx + bw + 4, by, bw, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Varsayılan"), b -> {
            c.resetMobs(); goTo(1);
        }).bounds(bx + (bw + 4) * 2, by, bw, 20).build());
        addRenderableWidget(Button.builder(Component.literal("< Ayarlar"), b -> goTo(0))
                .bounds(bx + (bw + 4) * 3, by, bw, 20).build());
    }

    // ---------------- Satış sayfası ----------------
    private void initSell() {
        ApexMobsConfig c = ApexMobsConfig.get();
        int tx = width / 2 - 214;
        cycle(tx, 24, 140, () -> "Otomatik satış: " + onOff(c.autoSell), () -> c.autoSell = !c.autoSell);
        cycle(tx + 144, 24, 140, () -> c.sellEveryMinutes == 0 ? "Zaman: envanter dolunca" : "Zaman: dolunca + " + c.sellEveryMinutes + " dk'da bir",
                () -> c.sellEveryMinutes = next(SELL_EVERY, c.sellEveryMinutes));
        addRenderableWidget(Button.builder(Component.literal("Sipariş: " + (c.orderOwner.isEmpty() ? "Herkes" : c.orderOwner)), b -> {})
                .bounds(tx + 288, 24, 140, 20).build()).active = false;

        java.util.List<String> items = new java.util.ArrayList<>(ApexMobsConfig.SELL_CANDIDATES);
        for (String id : c.sellItems) if (!items.contains(id)) items.add(id);
        for (String id : c.orderItems) if (!items.contains(id)) items.add(id); // /apexmobs sat ekle ile eklenenler
        int cols = 4, w = 104, h = 16, gapY = 18, gapX = 4;
        int total = cols * w + (cols - 1) * gapX;
        int x0 = width / 2 - total / 2, y0 = 50;
        int max = Math.min(items.size(), 36);
        for (int i = 0; i < max; i++) {
            String id = items.get(i);
            addRenderableWidget(Button.builder(itemLabel(id, c), b -> {
                // satma -> sat -> önce sipariş, sonra sat -> satma
                if (c.orderItems.contains(id)) { c.orderItems.remove(id); c.sellItems.remove(id); }
                else if (c.sellItems.contains(id)) c.orderItems.add(id);
                else c.sellItems.add(id);
                b.setMessage(itemLabel(id, c));
            }).bounds(x0 + (i % cols) * (w + gapX), y0 + (i / cols) * gapY, w, h).build());
        }
        int by = y0 + ((max + cols - 1) / cols) * gapY + 6;
        addRenderableWidget(Button.builder(Component.literal("Hiçbirini satma"), b -> { c.sellItems.clear(); c.orderItems.clear(); goTo(2); })
                .bounds(width / 2 - 155, by, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Varsayılan"), b -> {
            c.sellItems = new java.util.HashSet<>(ApexMobsConfig.DEFAULT_SELL);
            c.sellItems.addAll(ApexMobsConfig.DEFAULT_ORDER);
            c.orderItems = new java.util.HashSet<>(ApexMobsConfig.DEFAULT_ORDER); goTo(2);
        }).bounds(width / 2 - 50, by, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("< Ayarlar"), b -> goTo(0))
                .bounds(width / 2 + 55, by, 100, 20).build());
    }

    private Component itemLabel(String id, ApexMobsConfig c) {
        Component name = Component.literal(id);
        for (net.minecraft.world.item.Item it : BuiltInRegistries.ITEM) {
            var key = BuiltInRegistries.ITEM.getKey(it);
            if (key.getNamespace().equals("minecraft") && key.getPath().equals(id)) {
                name = new net.minecraft.world.item.ItemStack(it).getHoverName();
                break;
            }
        }
        if (c.orderItems.contains(id)) {
            return Component.literal("★ ").append(name.copy()).withStyle(net.minecraft.ChatFormatting.GOLD);
        }
        return mark(name, c.sellItems.contains(id));
    }

    private Component mobLabel(String id, ApexMobsConfig c) {
        Component name = Component.literal(id);
        for (EntityType<?> t : BuiltInRegistries.ENTITY_TYPE) {
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(t);
            if (key.getNamespace().equals("minecraft") && key.getPath().equals(id)) { name = t.getDescription(); break; }
        }
        return mark(name, c.enabledMobs.contains(id));
    }

    // ---------------- Yardımcılar ----------------
    private void cycle(int x, int y, int w, Supplier<String> label, Runnable onClick) {
        addRenderableWidget(Button.builder(Component.literal(label.get()), b -> {
            onClick.run();
            b.setMessage(Component.literal(label.get()));
        }).bounds(x, y, w, 20).build());
    }

    private static int next(int[] values, int current) {
        for (int i = 0; i < values.length; i++) if (values[i] == current) return values[(i + 1) % values.length];
        return values[0];
    }

    private static double nextD(double[] values, double current) {
        for (int i = 0; i < values.length; i++) if (Math.abs(values[i] - current) < 0.01) return values[(i + 1) % values.length];
        return values[0];
    }

    private static String walkLabel(double r) {
        if (r <= 0) return "Kapalı";
        if (r < 0.6) return "Az";
        if (r < 0.9) return "Orta (3x3)";
        return "Geniş";
    }

    /** Açık: yeşil + ✔, kapalı: kırmızı + ✖ (renk görünmese de işaret görünür). */
    private static Component mark(Component name, boolean on) {
        return Component.literal(on ? "✔ " : "✖ ")
                .append(name.copy())
                .withStyle(on ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.RED);
    }

    private static String onOff(boolean b) { return b ? "Açık" : "Kapalı"; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        String t = page == 0 ? "Apex Mobs — Ayarlar"
                : page == 1 ? "Apex Mobs — Moblar (" + ApexMobsConfig.get().enabledMobs.size() + "/" + ApexMobsConfig.ALL_MOBS.size() + ")"
                : "Satış: ✔ yeşil = sat   ★ sarı = önce siparişe ver, kalanı sat";
        g.centeredText(font, t, width / 2, 10, 0xFFFFFFFF);
        if (page == 2) {
            g.centeredText(font, "Listede olmayan item: eline al, /apexmobs sat ekle veya /apexmobs siparis ekle", width / 2, height - 12, 0xFFAAAAAA);
        }
        if (page == 0) {
            g.centeredText(font, "J: başlat/durdur   M: bu menü   /apexmobs ekle <isim>: oyuncu listesi",
                    width / 2, height - 12, 0xFFAAAAAA);
        }
    }

    @Override
    public void onClose() {
        ApexMobsConfig.save();
        if (minecraft != null) minecraft.setScreen(parent);
    }
}
