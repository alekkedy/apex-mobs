package net.apex.apexmobs;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class ApexMobsConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("apexmobs.json");

    /** Moblar sayfasındaki 37 mob (minecraft id). */
    public static final List<String> ALL_MOBS = List.of(
            "zombie", "husk", "drowned", "zombie_villager", "skeleton", "stray", "bogged",
            "wither_skeleton", "creeper", "spider", "cave_spider", "witch", "enderman",
            "zombified_piglin", "piglin", "piglin_brute", "blaze", "ghast", "magma_cube",
            "slime", "silverfish", "endermite", "phantom", "guardian", "elder_guardian",
            "pillager", "vindicator", "evoker", "ravager", "vex", "shulker", "hoglin",
            "zoglin", "warden", "breeze", "wither", "ender_dragon");

    /** Satış sayfasında hazır gelen moblardan düşen itemler (minecraft id). */
    public static final List<String> SELL_CANDIDATES = List.of(
            "rotten_flesh", "bone", "arrow", "string", "spider_eye", "gunpowder", "ender_pearl",
            "blaze_rod", "gold_nugget", "gold_ingot", "slime_ball", "magma_cream", "ghast_tear",
            "coal", "phantom_membrane", "prismarine_shard", "prismarine_crystals", "emerald",
            "iron_ingot", "redstone", "glowstone_dust", "sugar", "glass_bottle", "stick",
            "wither_skeleton_skull", "potion", "bow", "stone_sword", "golden_sword", "carrot", "potato");

    public static final Set<String> DEFAULT_ORDER = Set.of("potion", "string");

    public static final Set<String> DEFAULT_SELL = Set.of("rotten_flesh", "bone", "arrow", "string", "gunpowder");

    public static final Set<String> DEFAULT_OFF = Set.of("spider", "cave_spider", "zombified_piglin", "enderman");

    public enum RotationMode { CLOCKWISE, NEAREST }
    public enum PlayerAction { PAUSE, DISCONNECT }

    // Vuruş
    public RotationMode rotationMode = RotationMode.CLOCKWISE;
    public boolean skipAirborne = true;
    public int hitIntervalIndex = 1;             // ApexMobsScreen.INTERVALS içinden

    // Yürüme (blok, ortadan kenara; 0 = kapalı)
    public double walkRadius = 0.7;

    // Kılıç
    public int swordThreshold = 10;              // yüzde
    public boolean hitUntilBreak = false;
    public boolean backupSword = true;

    // Yemek
    public int eatHunger = 14;                   // 0 = kapalı

    // Güvenlik
    public int playerRadius = 16;                // 0 = kapalı
    public PlayerAction playerAction = PlayerAction.PAUSE;
    public List<String> friends = new ArrayList<>();
    public int stopHealthHearts = 5;             // 0 = kapalı

    // Durma hedefleri
    public boolean stopWhenInventoryFull = false;

    // Otomatik satış (/sat menüsü)
    public boolean autoSell = false;
    public String sellCommand = "sat";
    public int sellEveryMinutes = 0;      // 0 = sadece envanter dolunca, yoksa bu kadar dakikada bir de
    public Set<String> sellItems = new HashSet<>(DEFAULT_SELL);

    // Sipariş teslimi (/sipariş menüsü). Buradaki itemler önce siparişe teslim edilir, kalanı satılır.
    public String orderCommand = "sipariş";
    public Set<String> orderItems = new HashSet<>(DEFAULT_ORDER);
    public String orderOwner = "Alekkw";   // sadece bu oyuncunun siparişlerine teslim et (boş = herkes)
    public int configVersion = 0;
    public int xpLevelTarget = 0;                // 0 = kapalı
    public int mobKillTarget = 0;                // 0 = kapalı

    // Diğer
    public boolean sound = true;
    public boolean hud = true;

    public Set<String> enabledMobs = new HashSet<>();

    private static ApexMobsConfig instance;

    public static ApexMobsConfig get() {
        if (instance == null) load();
        return instance;
    }

    public static void load() {
        try {
            if (Files.exists(PATH)) {
                try (Reader r = Files.newBufferedReader(PATH)) {
                    instance = GSON.fromJson(r, ApexMobsConfig.class);
                }
            }
        } catch (Exception e) {
            ApexMobs.LOGGER.warn("Apex Mobs ayarları okunamadı, varsayılanlar kullanılıyor", e);
        }
        if (instance == null) {
            instance = new ApexMobsConfig();
            instance.resetMobs();
        }
        instance.sanitize();
    }

    public static void save() {
        get().sanitize();
        try (Writer w = Files.newBufferedWriter(PATH)) {
            GSON.toJson(instance, w);
        } catch (Exception e) {
            ApexMobs.LOGGER.warn("Apex Mobs ayarları kaydedilemedi", e);
        }
    }

    public void resetMobs() {
        enabledMobs = new HashSet<>();
        for (String id : ALL_MOBS) if (!DEFAULT_OFF.contains(id)) enabledMobs.add(id);
    }

    public boolean isFriend(String name) {
        for (String f : friends) if (f.equalsIgnoreCase(name)) return true;
        return false;
    }

    private void sanitize() {
        if (rotationMode == null) rotationMode = RotationMode.CLOCKWISE;
        if (playerAction == null) playerAction = PlayerAction.PAUSE;
        if (friends == null) friends = new ArrayList<>();
        if (enabledMobs == null) resetMobs();
        if (sellItems == null) sellItems = new HashSet<>(DEFAULT_SELL);
        if (orderItems == null) orderItems = new HashSet<>();
        if (orderOwner == null) orderOwner = "";
        orderOwner = orderOwner.trim();
        if (configVersion < 2) { // eski ayar dosyası: sipariş için sadece iksir + ip
            orderItems = new HashSet<>(DEFAULT_ORDER);
            sellItems.addAll(DEFAULT_ORDER);
            if (orderOwner.isEmpty()) orderOwner = "Alekkw";
            configVersion = 2;
        }
        if (orderCommand == null || orderCommand.isBlank()) orderCommand = "sipariş";
        orderCommand = orderCommand.trim();
        if (orderCommand.startsWith("/")) orderCommand = orderCommand.substring(1);
        if (sellCommand == null || sellCommand.isBlank()) sellCommand = "sat";
        sellCommand = sellCommand.trim();
        if (sellCommand.startsWith("/")) sellCommand = sellCommand.substring(1);
        if (hitIntervalIndex < 0 || hitIntervalIndex >= ApexMobsScreen.INTERVALS.length) hitIntervalIndex = 1;
    }
}
