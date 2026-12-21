package net.apex.apexmobs;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public class MobFarmer {
    public static final MobFarmer INSTANCE = new MobFarmer();

    private static final Set<Item> BAD_FOOD = Set.of(
            Items.ROTTEN_FLESH, Items.POISONOUS_POTATO, Items.CHICKEN, Items.CHORUS_FRUIT,
            Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE, Items.SPIDER_EYE,
            Items.PUFFERFISH, Items.SUSPICIOUS_STEW);

    public enum State { OFF, RUNNING, PAUSED_PLAYER, WAITING }

    private final Random random = new Random();
    private State state = State.OFF;
    private String statusNote = "";
    private long tick = 0;

    private long nextAttackTick = 0;
    private Entity lockedTarget = null;
    private float aimOffsetYaw = 0, aimOffsetPitch = 0;

    private int swordSlot = 0;
    private boolean eating = false;
    private int eatTicks = 0;

    private long resumeTick = 0;
    private long lastWarnTick = -10000;

    // Yürüme
    private Vec3 anchor = null;
    private Vec3 walkTarget = null;
    private long nextWalkTick = 0;
    private int walkTicks = 0;

    private int startLevel = 0;
    private int kills = 0;
    private int hits = 0;
    private final Map<Integer, Long> hitEntities = new HashMap<>();

    public State getState() { return state; }
    public String getStatusNote() { return statusNote; }
    public int getKills() { return kills; }
    public int getHits() { return hits; }
    public boolean isActive() { return state != State.OFF; }

    // ================= Başlat / durdur =================
    public void toggle(Minecraft mc) {
        if (isActive()) stop(mc, "Apex Mobs durduruldu.", false);
        else start(mc);
    }

    public void start(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return;
        if (!isSword(p.getMainHandItem())) {
            msg(p, Component.literal("Apex Mobs: önce kılıcını eline al!").withStyle(ChatFormatting.RED));
            ping(mc);
            return;
        }
        state = State.RUNNING;
        statusNote = "";
        swordSlot = p.getInventory().getSelectedSlot();
        startLevel = p.experienceLevel;
        kills = 0;
        hits = 0;
        hitEntities.clear();
        lockedTarget = null;
        eating = false;
        anchor = new Vec3(Math.floor(p.getX()) + 0.5, p.getY(), Math.floor(p.getZ()) + 0.5);
        walkTarget = null;
        scheduleWalk();
        scheduleAttack();
        msg(p, Component.literal("Apex Mobs başladı.").withStyle(ChatFormatting.GREEN));
    }

    public void stop(Minecraft mc, String reason, boolean warn) {
        if (!isActive()) return;
        state = State.OFF;
        statusNote = "";
        releaseKeys(mc);
        if (eating && mc.player != null) mc.player.getInventory().setSelectedSlot(swordSlot);
        eating = false;
        lockedTarget = null;
        if (mc.player != null && reason != null) {
            msg(mc.player, Component.literal(reason + "  (Öldürülen: " + kills + ", Vuruş: " + hits + ")")
                    .withStyle(warn ? ChatFormatting.RED : ChatFormatting.YELLOW));
        }
        ping(mc);
    }

    // ================= Her tick =================
    public void tick(Minecraft mc) {
        tick++;
        if (!isActive()) return;
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null) {
            state = State.OFF;
            return;
        }
        ApexMobsConfig cfg = ApexMobsConfig.get();

        if (p.isDeadOrDying()) { stop(mc, "Öldün, Apex Mobs durdu.", true); return; }

        // Ekran açıksa ya da izleyicideysen bekle
        if (mc.screen != null || p.isSpectator()) {
            releaseKeys(mc);
            if (state == State.RUNNING) { state = State.WAITING; statusNote = "Ekran açık, bekliyor"; }
            return;
        }
        if (state == State.WAITING) { state = State.RUNNING; statusNote = ""; }

        // Yakında oyuncu
        String near = nearbyStranger(mc, p, cfg);
        if (near != null) {
            if (cfg.playerAction == ApexMobsConfig.PlayerAction.DISCONNECT) {
                stop(mc, null, true);
                if (mc.getConnection() != null) {
                    mc.getConnection().getConnection().disconnect(
                            Component.literal("Apex Mobs: " + near + " yaklaştı, oyundan çıkıldı."));
                }
                return;
            }
            if (state != State.PAUSED_PLAYER) {
                state = State.PAUSED_PLAYER;
                releaseKeys(mc);
                if (eating) { p.getInventory().setSelectedSlot(swordSlot); eating = false; }
                msg(p, Component.literal("Apex Mobs: " + near + " yaklaştı, durdu.").withStyle(ChatFormatting.GOLD));
                ping(mc);
            }
            resumeTick = tick + 600; // uzaklaştıktan 30 sn sonra
            statusNote = near + " yakında";
            return;
        }
        if (state == State.PAUSED_PLAYER) {
            long left = (resumeTick - tick) / 20;
            statusNote = "Devam: " + left + " sn";
            if (tick < resumeTick) return;
            state = State.RUNNING;
            statusNote = "";
            msg(p, Component.literal("Apex Mobs devam ediyor.").withStyle(ChatFormatting.GREEN));
        }

        // Can
        if (cfg.stopHealthHearts > 0 && p.getHealth() <= cfg.stopHealthHearts * 2) {
            stop(mc, "Canın azaldı, Apex Mobs durdu.", true);
            return;
        }

        countKills(mc);

        if (cfg.xpLevelTarget > 0 && p.experienceLevel - startLevel >= cfg.xpLevelTarget) {
            stop(mc, cfg.xpLevelTarget + " seviye XP kasıldı, Apex Mobs durdu.", false); return;
        }
        if (cfg.mobKillTarget > 0 && kills >= cfg.mobKillTarget) {
            stop(mc, cfg.mobKillTarget + " mob öldürüldü, Apex Mobs durdu.", false); return;
        }
        if (cfg.stopWhenInventoryFull && inventoryFull(p)) {
            stop(mc, "Envanter doldu, Apex Mobs durdu.", false); return;
        }

        if (handleEating(mc, p, cfg)) return;
        if (!handleSword(mc, p, cfg)) return;

        handleWalking(mc, p, cfg);
        if (cfg.rotationMode == ApexMobsConfig.RotationMode.CLOCKWISE) clockwise(mc, p, cfg);
        else nearest(mc, p, cfg);
    }

    // ================= Oyuncu =================
    private String nearbyStranger(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        if (cfg.playerRadius <= 0) return null;
        double r2 = (double) cfg.playerRadius * cfg.playerRadius;
        for (AbstractClientPlayer o : mc.level.players()) {
            if (o == p || o.isSpectator()) continue;
            String name = o.getName().getString();
            if (cfg.isFriend(name)) continue;
            if (o.distanceToSqr(p) <= r2) return name;
        }
        return null;
    }

    // ================= Kılıç =================
    public static boolean isSword(ItemStack s) {
        return !s.isEmpty() && s.is(ItemTags.SWORDS);
    }

    private boolean swordOk(ItemStack s, ApexMobsConfig cfg) {
        if (!isSword(s)) return false;
        if (cfg.hitUntilBreak || !s.isDamageableItem()) return true;
        double left = (s.getMaxDamage() - s.getDamageValue()) * 100.0 / s.getMaxDamage();
        return left >= cfg.swordThreshold;
    }

    /** Kılıç kullanılabilir değilse yedeğe geçer; olmazsa durur. false = bu tick saldırma. */
    private boolean handleSword(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        var inv = p.getInventory();
        if (inv.getSelectedSlot() != swordSlot) inv.setSelectedSlot(swordSlot);
        if (swordOk(inv.getItem(swordSlot), cfg)) return true;

        if (cfg.backupSword) {
            for (int i = 0; i < 9; i++) {
                if (i != swordSlot && swordOk(inv.getItem(i), cfg)) {
                    swordSlot = i;
                    inv.setSelectedSlot(i);
                    msg(p, Component.literal("Apex Mobs: yedek kılıca geçildi.").withStyle(ChatFormatting.AQUA));
                    return false;
                }
            }
            for (int i = 9; i < 36; i++) {
                if (swordOk(inv.getItem(i), cfg)) {
                    swapToHotbar(mc, p, i, swordSlot);
                    msg(p, Component.literal("Apex Mobs: yedek kılıca geçildi.").withStyle(ChatFormatting.AQUA));
                    return false;
                }
            }
        }
        stop(mc, cfg.backupSword ? "Kullanılabilir kılıç kalmadı, Apex Mobs durdu." : "Kılıç eşiğin altına indi, Apex Mobs durdu.", true);
        return false;
    }

    private void swapToHotbar(Minecraft mc, LocalPlayer p, int invSlot, int hotbar) {
        // Oyuncu envanteri menüsünde ana envanter yuvaları 9-35 aynı numaradır.
        mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, invSlot, hotbar, ContainerInput.SWAP, p);
    }

    // ================= Yemek =================
    private boolean handleEating(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        var inv = p.getInventory();
        if (eating) {
            releaseMovement(mc);
            eatTicks++;
            mc.options.keyUse.setDown(true);
            if ((eatTicks > 5 && !p.isUsingItem()) || eatTicks > 80) {
                mc.options.keyUse.setDown(false);
                inv.setSelectedSlot(swordSlot);
                eating = false;
                nextAttackTick = Math.max(nextAttackTick, tick + 5 + random.nextInt(10));
            }
            return true;
        }
        if (cfg.eatHunger <= 0) return false;
        int food = p.getFoodData().getFoodLevel();
        if (food >= cfg.eatHunger) return false;

        int best = -1, bestNutrition = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || BAD_FOOD.contains(s.getItem())) continue;
            FoodProperties fp = s.get(DataComponents.FOOD);
            if (fp == null) continue;
            if (fp.nutrition() > bestNutrition) { bestNutrition = fp.nutrition(); best = i; }
        }
        if (best < 0) {
            if (food <= 6) { stop(mc, "Yemek kalmadı ve açlık çok düştü, Apex Mobs durdu.", true); return true; }
            if (tick - lastWarnTick > 600) {
                msg(p, Component.literal("Apex Mobs: envanterde yemek yok!").withStyle(ChatFormatting.RED));
                ping(mc);
                lastWarnTick = tick;
            }
            return false;
        }

        int eatSlot = best;
        if (best >= 9) {
            int target = -1;
            for (int i = 0; i < 9; i++) if (i != swordSlot && inv.getItem(i).isEmpty()) { target = i; break; }
            if (target < 0) target = swordSlot == 8 ? 7 : 8;
            swapToHotbar(mc, p, best, target);
            eatSlot = target;
        }
        inv.setSelectedSlot(eatSlot);
        eating = true;
        eatTicks = 0;
        return true;
    }

    // ================= Hedef seçimi =================
    private boolean validTarget(LocalPlayer p, Entity e, ApexMobsConfig cfg) {
        if (!(e instanceof LivingEntity le) || !le.isAlive()) return false;
        if (e.hasCustomName()) return false; // isimli moblar asla
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
        if (!cfg.enabledMobs.contains(id)) return false;
        if (cfg.skipAirborne && !e.onGround() && !e.isInWater()) return false;
        if (!inReach(p, e)) return false;
        return p.hasLineOfSight(e); // duvar arkası yok
    }

    private boolean inReach(LocalPlayer p, Entity e) {
        Vec3 eye = p.getEyePosition();
        return eye.distanceToSqr(e.getBoundingBox().getCenter()) <= 3.0 * 3.0;
    }

    // ================= Dönüş: saat yönü =================
    private void clockwise(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        if (lockedTarget != null && !validTarget(p, lockedTarget, cfg)) lockedTarget = null;

        if (lockedTarget == null) {
            // yavaşça saat yönünde dön, önüne gelen ilk mobu kilitle
            p.setYRot(p.getYRot() + 2.0f + random.nextFloat() * 1.5f);
            p.setXRot(p.getXRot() + (10f - p.getXRot()) * 0.1f);
            for (Entity e : mc.level.entitiesForRendering()) {
                if (!validTarget(p, e, cfg)) continue;
                float[] want = anglesTo(p, e);
                if (Math.abs(Mth.wrapDegrees(want[0] - p.getYRot())) < 25f) {
                    lockedTarget = e;
                    aimOffsetYaw = (random.nextFloat() - 0.5f) * 6f;
                    aimOffsetPitch = (random.nextFloat() - 0.5f) * 4f;
                    break;
                }
            }
            return;
        }

        if (aimAt(p, lockedTarget, 0.18f + random.nextFloat() * 0.15f)) attack(mc, p, lockedTarget);
    }

    // ================= Dönüş: en yakın (dönmeden) =================
    private void nearest(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        Entity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!validTarget(p, e, cfg)) continue;
            double d = p.distanceToSqr(e);
            if (d < bestD) { bestD = d; best = e; }
        }
        if (best == null) return;
        if (best != lockedTarget) {
            lockedTarget = best;
            aimOffsetYaw = (random.nextFloat() - 0.5f) * 6f;
            aimOffsetPitch = (random.nextFloat() - 0.5f) * 4f;
        }
        if (aimAt(p, best, 0.35f + random.nextFloat() * 0.2f)) attack(mc, p, best);
    }

    /** Bakışı hedefe doğru çevirir; yeterince bakıyorsa true. */
    private boolean aimAt(LocalPlayer p, Entity target, float speed) {
        float[] want = anglesTo(p, target);
        float dYaw = Mth.wrapDegrees(want[0] + aimOffsetYaw - p.getYRot());
        float dPitch = want[1] + aimOffsetPitch - p.getXRot();
        p.setYRot(p.getYRot() + dYaw * speed);
        p.setXRot(Mth.clamp(p.getXRot() + dPitch * speed, -90f, 90f));
        return Math.abs(dYaw) < 12f && Math.abs(dPitch) < 12f;
    }

    private void attack(Minecraft mc, LocalPlayer p, Entity target) {
        if (tick < nextAttackTick) return;
        if (p.getAttackStrengthScale(0.5f) < 1.0f) return;
        mc.gameMode.attack(p, target);
        p.swing(InteractionHand.MAIN_HAND);
        hits++;
        hitEntities.put(target.getId(), tick);
        scheduleAttack();
    }

    private float[] anglesTo(LocalPlayer p, Entity e) {
        Vec3 eye = p.getEyePosition();
        Vec3 c = e.getBoundingBox().getCenter();
        double dx = c.x - eye.x, dy = c.y - eye.y, dz = c.z - eye.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = Mth.clamp((float) -Math.toDegrees(Math.atan2(dy, h)), -90f, 90f);
        return new float[]{yaw, pitch};
    }

    // ================= Sayaç =================
    private void countKills(Minecraft mc) {
        Iterator<Map.Entry<Integer, Long>> it = hitEntities.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Long> en = it.next();
            Entity e = mc.level.getEntity(en.getKey());
            long age = tick - en.getValue();
            if (e == null || !e.isAlive()) {
                if (age <= 40) kills++;
                it.remove();
            } else if (age > 200) it.remove();
        }
    }

    // ================= Yardımcılar =================
    private void scheduleAttack() {
        double[] iv = ApexMobsScreen.INTERVALS[ApexMobsConfig.get().hitIntervalIndex];
        double sec = iv[0] + random.nextDouble() * (iv[1] - iv[0]);
        nextAttackTick = tick + Math.max(1, Math.round(sec * 20));
    }

    private boolean inventoryFull(LocalPlayer p) {
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) return false;
        return true;
    }

    private void releaseKeys(Minecraft mc) {
        mc.options.keyUse.setDown(false);
        releaseMovement(mc);
        walkTarget = null;
    }

    private void releaseMovement(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
    }

    // ================= Yürüme =================
    private static final double[][] SPOTS = {
            {0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private void scheduleWalk() {
        double[] d = ApexMobsScreen.WALK_DELAYS;
        nextWalkTick = tick + Math.round((d[0] + random.nextDouble() * (d[1] - d[0])) * 20);
    }

    private void handleWalking(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        if (cfg.walkRadius <= 0 || anchor == null) { releaseMovement(mc); return; }

        if (walkTarget == null) {
            if (tick < nextWalkTick) return;
            // ortaya, kenarlara ya da köşelere; ortaya biraz daha sık
            double[] spot = random.nextFloat() < 0.3f ? SPOTS[0] : SPOTS[1 + random.nextInt(SPOTS.length - 1)];
            double r = cfg.walkRadius;
            double jitter = 0.15;
            walkTarget = new Vec3(
                    anchor.x + spot[0] * r + (random.nextDouble() - 0.5) * jitter,
                    anchor.y,
                    anchor.z + spot[1] * r + (random.nextDouble() - 0.5) * jitter);
            walkTicks = 0;
        }

        double dx = walkTarget.x - p.getX();
        double dz = walkTarget.z - p.getZ();
        walkTicks++;
        if (dx * dx + dz * dz < 0.15 * 0.15 || walkTicks > 50) {
            releaseMovement(mc);
            walkTarget = null;
            scheduleWalk();
            return;
        }

        // dünya yönünü oyuncunun bakışına göre ileri/geri/sol/sağ tuşlarına çevir
        double yaw = Math.toRadians(p.getYRot());
        double fwd = dx * -Math.sin(yaw) + dz * Math.cos(yaw);
        double left = dx * Math.cos(yaw) + dz * Math.sin(yaw);
        mc.options.keyUp.setDown(fwd > 0.08);
        mc.options.keyDown.setDown(fwd < -0.08);
        mc.options.keyLeft.setDown(left > 0.08);
        mc.options.keyRight.setDown(left < -0.08);
    }

    private void ping(Minecraft mc) {
        if (ApexMobsConfig.get().sound) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.2f, 0.6f));
        }
    }

    private void msg(LocalPlayer p, Component c) {
        Minecraft.getInstance().gui.getChat().addClientSystemMessage(c);
    }
}
