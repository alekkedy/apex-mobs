package net.apex.apexmobs;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ApexMobs implements ClientModInitializer {
    private static int orderHeld(boolean add, net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource src) {
        var p = Minecraft.getInstance().player;
        if (p == null) return 0;
        var stack = p.getMainHandItem();
        if (stack.isEmpty()) { src.sendFeedback(Component.literal("Eline bir item al.")); return 0; }
        String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        ApexMobsConfig c = ApexMobsConfig.get();
        if (add) { c.orderItems.add(id); c.sellItems.add(id); } else c.orderItems.remove(id);
        ApexMobsConfig.save();
        src.sendFeedback(Component.literal(stack.getHoverName().getString() + (add ? " önce siparişe teslim edilecek." : " sipariş listesinden çıkarıldı.")));
        return 1;
    }

    private static int sellHeld(boolean add, net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource src) {
        var p = Minecraft.getInstance().player;
        if (p == null) return 0;
        var stack = p.getMainHandItem();
        if (stack.isEmpty()) { src.sendFeedback(Component.literal("Eline bir item al.")); return 0; }
        String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        ApexMobsConfig c = ApexMobsConfig.get();
        if (add) c.sellItems.add(id); else c.sellItems.remove(id);
        ApexMobsConfig.save();
        src.sendFeedback(Component.literal(stack.getHoverName().getString() + (add ? " satış listesine eklendi." : " satış listesinden çıkarıldı.")));
        return 1;
    }

    public static final String MOD_ID = "apexmobs";
    public static final Logger LOGGER = LoggerFactory.getLogger("Apex Mobs");

    public static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));

    public static KeyMapping toggleKey;
    public static KeyMapping menuKey;

    @Override
    public void onInitializeClient() {
        ApexMobsConfig.load();

        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.apexmobs.toggle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, CATEGORY));
        menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.apexmobs.menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (toggleKey.consumeClick()) MobFarmer.INSTANCE.toggle(mc);
            while (menuKey.consumeClick()) mc.setScreen(new ApexMobsScreen(mc.screen));
            MobFarmer.INSTANCE.tick(mc);
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) ->
                mc.execute(() -> MobFarmer.INSTANCE.stop(mc, null, false)));

        // Sol üstte durum satırı
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "status"), (g, tickCounter) -> {
            MobFarmer f = MobFarmer.INSTANCE;
            if (!ApexMobsConfig.get().hud || !f.isActive()) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.options.hideGui) return;
            String state = switch (f.getState()) {
                case RUNNING -> "§aÇalışıyor";
                case PAUSED_PLAYER -> "§6Bekliyor (" + f.getStatusNote() + ")";
                case WAITING -> "§eBekliyor (" + f.getStatusNote() + ")";
                case SELLING -> "§bSatılıyor";
                case ORDERING -> "§bSiparişe teslim ediliyor";
                default -> "§cKapalı";
            };
            g.text(mc.font, "Apex Mobs: " + state, 4, 4, 0xFFFFFFFF);
            g.text(mc.font, "Öldürülen: " + f.getKills() + "  Vuruş: " + f.getHits(), 4, 14, 0xFFDDDDDD);
        });

        // Oyuncu listesi: /apexmobs ekle|sil <isim>, /apexmobs liste
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("apexmobs")
                        .then(ClientCommands.literal("liste").executes(ctx -> {
                            var list = ApexMobsConfig.get().friends;
                            ctx.getSource().sendFeedback(Component.literal(
                                    list.isEmpty() ? "Listen boş." : "Liste: " + String.join(", ", list)));
                            return 1;
                        }))
                        .then(ClientCommands.literal("siparis")
                                .then(ClientCommands.literal("kisi")
                                        .then(ClientCommands.argument("isim", StringArgumentType.word()).executes(ctx -> {
                                            String n = StringArgumentType.getString(ctx, "isim");
                                            ApexMobsConfig.get().orderOwner = n.equals("herkes") ? "" : n;
                                            ApexMobsConfig.save();
                                            ctx.getSource().sendFeedback(Component.literal(n.equals("herkes")
                                                    ? "Herkesin siparişine teslim edilecek."
                                                    : "Sadece " + n + " adlı oyuncunun siparişlerine teslim edilecek."));
                                            return 1;
                                        })))
                                .then(ClientCommands.literal("ekle").executes(ctx -> orderHeld(true, ctx.getSource())))
                                .then(ClientCommands.literal("sil").executes(ctx -> orderHeld(false, ctx.getSource()))))
                        .then(ClientCommands.literal("sat")
                                .then(ClientCommands.literal("ekle").executes(ctx -> sellHeld(true, ctx.getSource())))
                                .then(ClientCommands.literal("sil").executes(ctx -> sellHeld(false, ctx.getSource()))))
                        .then(ClientCommands.literal("ekle")
                                .then(ClientCommands.argument("isim", StringArgumentType.word()).executes(ctx -> {
                                    String n = StringArgumentType.getString(ctx, "isim");
                                    ApexMobsConfig c = ApexMobsConfig.get();
                                    if (!c.isFriend(n)) c.friends.add(n);
                                    ApexMobsConfig.save();
                                    ctx.getSource().sendFeedback(Component.literal(n + " listeye eklendi."));
                                    return 1;
                                })))
                        .then(ClientCommands.literal("sil")
                                .then(ClientCommands.argument("isim", StringArgumentType.word()).executes(ctx -> {
                                    String n = StringArgumentType.getString(ctx, "isim");
                                    ApexMobsConfig.get().friends.removeIf(f -> f.equalsIgnoreCase(n));
                                    ApexMobsConfig.save();
                                    ctx.getSource().sendFeedback(Component.literal(n + " listeden çıkarıldı."));
                                    return 1;
                                })))));
    }
}
