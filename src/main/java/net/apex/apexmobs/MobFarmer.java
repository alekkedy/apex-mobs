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
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public class MobFarmer {
    public static final MobFarmer INSTANCE = new MobFarmer();

    private static final Set<Item> BAD_FOOD = Set.of(
            Items.ROTTEN_FLESH, Items.POISONOUS_POTATO, Items.CHICKEN, Items.CHORUS_FRUIT,
            Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE, Items.SPIDER_EYE,
            Items.PUFFERFISH, Items.SUSPICIOUS_STEW);

    public enum State { OFF, RUNNING, PAUSED_PLAYER, WAITING, SELLING, ORDERING }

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
        nextPeriodicSell = tick + ApexMobsConfig.get().sellEveryMinutes * 1200L;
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

        // Satış sürüyorsa onu yürüt
        if (state == State.SELLING) { tickSelling(mc, p, cfg); return; }
        if (state == State.ORDERING) { tickOrders(mc, p, cfg); return; }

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
        boolean periodic = cfg.autoSell && cfg.sellEveryMinutes > 0 && tick >= nextPeriodicSell;
        if (periodic) nextPeriodicSell = tick + cfg.sellEveryMinutes * 1200L + random.nextInt(1200); // +0-60 sn
        if (inventoryFull(p) || periodic) {
            if (cfg.autoSell && (tick >= sellCooldownUntil || periodic)) {
                orderRounds = 0;
                if (tick >= noOrderUntil && hasOrderable(p, cfg)) { startOrders(mc, p, cfg); return; }
                if (hasSellable(p, cfg)) { startSelling(mc, p, cfg); return; }
            }
            if (cfg.stopWhenInventoryFull && inventoryFull(p)) { stop(mc, "Envanter doldu, Apex Mobs durdu.", false); return; }
        }

        if (handleEating(mc, p, cfg)) return;
        if (!handleSword(mc, p, cfg)) return;

        behave(mc, p, cfg);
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

    // ================= Savaş ve hareket =================
    private static final double REACH = 3.0;
    private static final double CHASE_RANGE = 7.0;
    private static final long HIT_IGNORE_TICKS = 16;   // vurulan mob havaya uçarken takip etme

    // Doğal davranış
    private float idleYaw = 0, idlePitch = 10;
    private long nextIdleLookTick = 0;
    private float idleSpeed = 0.08f;
    private long sneakUntil = 0, nextSneakTick = 0;
    private boolean chasing = false;

    // Yumuşak dönüş (derece/tick hız, hızlanıp yavaşlar)
    private float yawVel = 0, pitchVel = 0;
    private float maxYawSpeed = 6f, maxPitchSpeed = 4f;
    private long nextSpeedChange = 0;

    // Doğallık: yavaş kayan el titremesi, geç tepki, hedefi geçip düzeltme
    private float driftYaw = 0, driftPitch = 0, driftVY = 0, driftVP = 0;
    private long reactUntil = 0;
    private float overshootYaw = 0;

    // Havadaki moblar: ne zamandan beri havada
    private final Map<Integer, Long> airborneSince = new HashMap<>();

    /** İnsan gibi dön: hedefe göre hız ayarla, hızlanıp yavaşla, bir anda zıplama. */
    private void turn(LocalPlayer p, float dYaw, float dPitch, float speedMul) {
        if (tick >= nextSpeedChange) { // her kişinin hızı sabit değildir
            maxYawSpeed = 4.5f + random.nextFloat() * 4f;
            maxPitchSpeed = 2.5f + random.nextFloat() * 2.5f;
            nextSpeedChange = tick + 20 + random.nextInt(60);
        }
        float wantYaw = Mth.clamp(dYaw * 0.22f, -maxYawSpeed * speedMul, maxYawSpeed * speedMul);
        float wantPitch = Mth.clamp(dPitch * 0.2f, -maxPitchSpeed * speedMul, maxPitchSpeed * speedMul);
        float accel = 0.18f + random.nextFloat() * 0.1f;
        yawVel += (wantYaw - yawVel) * accel;
        pitchVel += (wantPitch - pitchVel) * accel;

        // el titremesi: her tick değil, yavaşça kayan küçük sapma
        driftVY = driftVY * 0.9f + noise(0.03f);
        driftVP = driftVP * 0.9f + noise(0.02f);
        driftYaw = Mth.clamp(driftYaw + driftVY, -1.5f, 1.5f) * 0.98f;
        driftPitch = Mth.clamp(driftPitch + driftVP, -1.0f, 1.0f) * 0.98f;

        p.setYRot(p.getYRot() + yawVel + driftVY);
        p.setXRot(Mth.clamp(p.getXRot() + pitchVel + driftVP, -60f, 70f));
    }

    private void updateAirborne(Minecraft mc) {
        airborneSince.keySet().removeIf(id -> {
            Entity e = mc.level.getEntity(id);
            return e == null || e.onGround() || e.isInWater();
        });
    }

    /** Havada mı? (Takılı kalan moblar için: 'Havadakileri atla' kapalıysa 3 sn sonra sayılmaz.) */
    private boolean isAirborne(Entity e, ApexMobsConfig cfg) {
        if (e.onGround() || e.isInWater()) return false;
        long since = airborneSince.computeIfAbsent(e.getId(), k -> tick);
        return cfg.skipAirborne || tick - since < 60;
    }

    private void behave(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        updateAirborne(mc);
        if (lockedTarget != null && !validTarget(p, lockedTarget, cfg, REACH)) lockedTarget = null;

        List<Entity> nearby = new ArrayList<>();
        List<Entity> reachable = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!validTarget(p, e, cfg, CHASE_RANGE)) continue;
            nearby.add(e);
            if (inReach(p, e, REACH)) reachable.add(e);
        }

        handleSneak(mc, !nearby.isEmpty());

        // Hiç mob yok: normal oyuncu gibi etrafa bak, ara sıra gezin
        if (nearby.isEmpty()) {
            chasing = false;
            idleLook(p);
            handleWalking(mc, p, cfg);
            return;
        }

        // Mob var ama menzilde değil: yanına yürü
        if (reachable.isEmpty()) {
            Entity closest = closest(p, nearby);
            aimAt(p, closest, 0.5f);
            if (!chase(mc, p, cfg, closest)) handleWalking(mc, p, cfg);
            return;
        }

        if (chasing) { chasing = false; stopWalk(mc); }
        handleWalking(mc, p, cfg);

        if (cfg.rotationMode == ApexMobsConfig.RotationMode.CLOCKWISE) {
            if (lockedTarget == null) {
                // saat yönünde dön, önüne gelen mobu kilitle
                turn(p, 25f + noise(8f), 14f - p.getXRot(), 0.45f);
                for (Entity e : reachable) {
                    float[] want = anglesTo(p, e);
                    if (Math.abs(Mth.wrapDegrees(want[0] - p.getYRot())) < 25f) { lock(e); break; }
                }
                return;
            }
        } else {
            Entity best = closest(p, reachable);
            if (best != lockedTarget) lock(best);
        }

        float speed = cfg.rotationMode == ApexMobsConfig.RotationMode.CLOCKWISE ? 0.75f : 1.0f;
        if (aimAt(p, lockedTarget, speed)) attack(mc, p, lockedTarget);
    }

    private void lock(Entity e) {
        lockedTarget = e;
        aimOffsetYaw = noise(6f);
        aimOffsetPitch = noise(4f) + 2f; // çoğu kişi gövdenin biraz üstüne nişan alır
        reactUntil = tick + 3 + random.nextInt(7); // 150-450 ms tepki süresi
        float d = Mth.wrapDegrees(anglesTo(Minecraft.getInstance().player, e)[0] - Minecraft.getInstance().player.getYRot());
        overshootYaw = Math.abs(d) > 30f && random.nextFloat() < 0.7f
                ? Math.signum(d) * (2f + random.nextFloat() * 6f) : 0f;
    }

    private Entity closest(LocalPlayer p, List<Entity> list) {
        Entity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : list) {
            double d = p.distanceToSqr(e);
            if (d < bestD) { bestD = d; best = e; }
        }
        return best;
    }

    private boolean validTarget(LocalPlayer p, Entity e, ApexMobsConfig cfg, double range) {
        if (!(e instanceof LivingEntity le) || !le.isAlive()) return false;
        if (e.hasCustomName()) return false; // isimli moblar asla
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
        if (!cfg.enabledMobs.contains(id)) return false;
        Long hit = hitEntities.get(e.getId());
        if (hit != null && (tick - hit < HIT_IGNORE_TICKS || !e.onGround())) return false; // vurulup uçan mobu bırak
        if (isAirborne(e, cfg)) return false; // havadakine bakma, inince vur
        if (!inReach(p, e, range)) return false;
        if (anglesTo(p, e)[1] < -35f) return false; // çok yukarıdakine bakma
        return p.hasLineOfSight(e); // duvar arkası yok
    }

    private boolean inReach(LocalPlayer p, Entity e, double range) {
        Vec3 eye = p.getEyePosition();
        return eye.distanceToSqr(e.getBoundingBox().getCenter()) <= range * range;
    }

    /** Bakışı hedefe doğru çevirir (biraz titrek); yeterince bakıyorsa true. */
    private boolean aimAt(LocalPlayer p, Entity target, float speed) {
        if (tick < reactUntil) { // henüz fark etmedi: önceki hareket yavaşça sönsün
            turn(p, yawVel * 2f, pitchVel * 2f, 0.4f);
            return false;
        }
        float[] want = anglesTo(p, target);
        float dYaw = Mth.wrapDegrees(want[0] + aimOffsetYaw + overshootYaw - p.getYRot());
        float dPitch = want[1] + aimOffsetPitch - p.getXRot();
        if (Math.abs(dYaw) < 4f) overshootYaw *= 0.75f; // hedefi geçti, geri düzelt
        turn(p, dYaw, dPitch, speed);
        return Math.abs(dYaw - overshootYaw) < 12f && Math.abs(dPitch) < 12f;
    }

    private void attack(Minecraft mc, LocalPlayer p, Entity target) {
        if (tick < nextAttackTick) return;
        if (p.getAttackStrengthScale(0.5f) < 1.0f) return;

        if (random.nextFloat() < 0.07f) {
            // ıska: havaya salla
            p.swing(InteractionHand.MAIN_HAND);
            nextAttackTick = tick + 6 + random.nextInt(14);
            return;
        }
        mc.gameMode.attack(p, target);
        p.swing(InteractionHand.MAIN_HAND);
        hits++;
        hitEntities.put(target.getId(), tick);
        lockedTarget = null; // havaya uçan mobu takip etme
        scheduleAttack();
        if (random.nextFloat() < 0.12f) nextAttackTick += 10 + random.nextInt(25); // ara sıra duraksa
        // vurduktan sonra bakış biraz aşağı/yana kaysın
        idleYaw = p.getYRot() + noise(15f);
        idlePitch = 10f + random.nextFloat() * 12f;
        nextIdleLookTick = tick + 20 + random.nextInt(30);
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

    // ---- Boşta: etrafa bak ----
    private void idleLook(LocalPlayer p) {
        if (tick >= nextIdleLookTick) {
            float r = random.nextFloat();
            if (r < 0.35f) {
                // olduğu yerde dur, bakışı çok az oynat
                idleYaw = p.getYRot() + noise(6f);
                idlePitch = Mth.clamp(p.getXRot() + noise(4f), 0f, 35f);
                idleSpeed = 0.25f;
            } else if (r < 0.9f) {
                idleYaw = p.getYRot() + noise(55f);
                idlePitch = 2f + random.nextFloat() * 30f;
                idleSpeed = 0.35f + random.nextFloat() * 0.25f;
            } else {
                idleYaw = p.getYRot() + noise(120f); // ara sıra yana/arkaya
                idlePitch = 5f + random.nextFloat() * 20f;
                idleSpeed = 0.5f;
            }
            nextIdleLookTick = tick + 30 + random.nextInt(90);
        }
        turn(p, Mth.wrapDegrees(idleYaw - p.getYRot()), idlePitch - p.getXRot(), idleSpeed);
    }

    // ---- Shift ----
    private void handleSneak(Minecraft mc, boolean fighting) {
        if (tick < sneakUntil) { mc.options.keyShift.setDown(true); return; }
        mc.options.keyShift.setDown(false);
        if (tick < nextSneakTick) return;
        float chance = fighting ? 0.45f : 0.15f;
        if (random.nextFloat() < chance) {
            sneakUntil = random.nextFloat() < 0.3f
                    ? tick + 2 + random.nextInt(4)      // kısa shift dokunuşu
                    : tick + 15 + random.nextInt(50);   // bir süre eğil
        }
        nextSneakTick = tick + 80 + random.nextInt(260);
    }

    private float noise(float amount) {
        return (random.nextFloat() - 0.5f) * 2f * amount;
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
        mc.options.keyShift.setDown(false);
        mc.options.keyJump.setDown(false);
        walkTarget = null;
    }

    private void releaseMovement(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
    }

    // ================= Yürüme =================
    private void scheduleWalk() {
        double[] d = ApexMobsScreen.WALK_DELAYS;
        nextWalkTick = tick + Math.round((d[0] + random.nextDouble() * (d[1] - d[0])) * 20);
    }

    private int walkStopAt = -1;
    private int jumpTicks = 0;

    /** Ara sıra boş bir noktaya gezin. */
    private void handleWalking(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        if (cfg.walkRadius <= 0 || anchor == null) { releaseMovement(mc); walkTarget = null; return; }

        if (walkTarget == null) {
            if (tick < nextWalkTick) return;
            double r = cfg.walkRadius;
            for (int tries = 0; tries < 8 && walkTarget == null; tries++) {
                double ox = (random.nextInt(3) - 1) * r + noise(0.2f);
                double oz = (random.nextInt(3) - 1) * r + noise(0.2f);
                if (random.nextFloat() < 0.25f) { ox = noise(0.15f); oz = noise(0.15f); } // ortaya dön
                Vec3 t = new Vec3(anchor.x + ox, p.getY(), anchor.z + oz);
                if (pathFree(mc, p, t)) walkTarget = t;
            }
            walkTicks = 0;
            if (walkTarget == null) { scheduleWalk(); return; }
            if (lockedTarget == null && random.nextFloat() < 0.35f) {
                // yürüdüğü yöne dön
                idleYaw = (float) Math.toDegrees(Math.atan2(walkTarget.z - p.getZ(), walkTarget.x - p.getX())) - 90f;
                idlePitch = 8f + random.nextFloat() * 15f;
                idleSpeed = 0.4f;
                nextIdleLookTick = tick + 25 + random.nextInt(25);
            }
            walkStopAt = random.nextFloat() < 0.15f ? 6 + random.nextInt(8) : -1; // yarıda dur
            if (lockedTarget == null && random.nextFloat() < 0.06f) jumpTicks = 2; // nadiren zıpla
        }
        if (jumpTicks > 0) { mc.options.keyJump.setDown(true); jumpTicks--; }
        else mc.options.keyJump.setDown(false);
        if (walkStopAt > 0 && walkTicks >= walkStopAt) {
            stopWalk(mc);
            walkTarget = null;
            scheduleWalk();
            return;
        }
        if (stepTowards(mc, p, walkTarget, 50)) {
            walkTarget = null;
            scheduleWalk();
        }
    }

    /** Menzil dışındaki moba yürü. Gidecek boş yol yoksa false. */
    private boolean chase(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg, Entity mob) {
        if (cfg.walkRadius <= 0 || anchor == null) return false;
        double leash = cfg.walkRadius + 3.0; // başlangıçtan en fazla bu kadar uzaklaş
        Vec3 mp = new Vec3(mob.getX(), p.getY(), mob.getZ());
        Vec3 me = new Vec3(p.getX(), p.getY(), p.getZ());
        Vec3 dir = mp.subtract(me);
        double len = Math.sqrt(dir.x * dir.x + dir.z * dir.z);
        if (len < 0.01) return false;
        Vec3 goal = mp.subtract(dir.x / len * 2.0, 0, dir.z / len * 2.0); // moba 2 blok kala dur
        double ax = goal.x - anchor.x, az = goal.z - anchor.z;
        double ad = Math.sqrt(ax * ax + az * az);
        if (ad > leash) goal = new Vec3(anchor.x + ax / ad * leash, goal.y, anchor.z + az / ad * leash);
        if (!pathFree(mc, p, goal)) { if (chasing) stopWalk(mc); chasing = false; return false; }
        chasing = true;
        walkTarget = goal;
        if (stepTowards(mc, p, goal, 60)) { walkTarget = null; scheduleWalk(); }
        return true;
    }

    /** Hedef noktaya kadar duvara girmeden ve altında zemin olarak gidilebilir mi? */
    private boolean pathFree(Minecraft mc, LocalPlayer p, Vec3 target) {
        double dx = target.x - p.getX(), dz = target.z - p.getZ();
        int steps = Math.max(2, (int) Math.ceil(Math.sqrt(dx * dx + dz * dz) / 0.3));
        AABB box = p.getBoundingBox().deflate(0.02, 0, 0.02);
        for (int i = 1; i <= steps; i++) {
            double f = (double) i / steps;
            AABB b = box.move(dx * f, 0, dz * f);
            if (!mc.level.noCollision(p, b)) return false;                 // duvar/blok var
            if (mc.level.noCollision(p, b.move(0, -0.6, 0))) return false;  // altı boş, düşer
        }
        return true;
    }

    /** Bir adım yürü; vardıysa ya da takıldıysa true. */
    private boolean stepTowards(Minecraft mc, LocalPlayer p, Vec3 target, int maxTicks) {
        double dx = target.x - p.getX();
        double dz = target.z - p.getZ();
        walkTicks++;
        if (dx * dx + dz * dz < 0.2 * 0.2 || walkTicks > maxTicks || (walkTicks > 4 && p.horizontalCollision)) {
            stopWalk(mc);
            return true;
        }
        double yaw = Math.toRadians(p.getYRot());
        double fwd = dx * -Math.sin(yaw) + dz * Math.cos(yaw);
        double left = dx * Math.cos(yaw) + dz * Math.sin(yaw);
        mc.options.keyUp.setDown(fwd > 0.1);
        mc.options.keyDown.setDown(fwd < -0.1);
        mc.options.keyLeft.setDown(left > 0.1);
        mc.options.keyRight.setDown(left < -0.1);
        return false;
    }

    private void stopWalk(Minecraft mc) {
        releaseMovement(mc);
        walkTicks = 0;
    }

    private void ping(Minecraft mc) {
        if (ApexMobsConfig.get().sound) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.2f, 0.6f));
        }
    }

    private void msg(LocalPlayer p, Component c) {
        Minecraft.getInstance().gui.getChat().addClientSystemMessage(c);
    }

    // ================= Otomatik satış =================
    private enum SellPhase { WAIT_MENU, MOVING, CLOSING }
    private SellPhase sellPhase;
    private long sellPhaseStart = 0, nextSellAction = 0, sellCooldownUntil = 0;
    private int soldStacks = 0;
    private long nextPeriodicSell = 0;
    private int totalSold = 0;

    public int getTotalSold() { return totalSold; }

    private boolean isSellable(ItemStack s, ApexMobsConfig cfg) {
        if (s.isEmpty()) return false;
        String id = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        return cfg.sellItems.contains(id) && !cfg.orderItems.contains(id); // ★ olanlar sadece siparişe
    }

    private boolean hasSellable(LocalPlayer p, ApexMobsConfig cfg) {
        for (int i = 0; i < 36; i++) if (i != swordSlot && isSellable(p.getInventory().getItem(i), cfg)) return true;
        return false;
    }

    private void startSelling(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        releaseKeys(mc);
        if (eating) { p.getInventory().setSelectedSlot(swordSlot); eating = false; }
        lockedTarget = null;
        state = State.SELLING;
        statusNote = "Satılıyor";
        sellPhase = SellPhase.WAIT_MENU;
        sellPhaseStart = tick;
        soldStacks = 0;
        p.connection.sendCommand(cfg.sellCommand);
    }

    private void endSelling(Minecraft mc, LocalPlayer p, String note) {
        state = State.RUNNING;
        statusNote = "";
        sellCooldownUntil = tick + 200; // 10 sn içinde tekrar deneme
        if (note != null) msg(p, Component.literal(note).withStyle(ChatFormatting.AQUA));
    }

    private void tickSelling(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        AbstractContainerMenu menu = null;
        if (mc.screen instanceof AbstractContainerScreen<?> cs && !(mc.screen instanceof InventoryScreen)) {
            menu = cs.getMenu();
        }

        switch (sellPhase) {
            case WAIT_MENU -> {
                if (menu != null) {
                    sellPhase = SellPhase.MOVING;
                    nextSellAction = tick + 6 + random.nextInt(10); // menüye bakıp başla
                } else if (tick - sellPhaseStart > 100) {
                    endSelling(mc, p, "Apex Mobs: /" + cfg.sellCommand + " menüsü açılmadı.");
                    sellCooldownUntil = tick + 1200; // 1 dk bekle
                }
            }
            case MOVING -> {
                if (menu == null) { endSelling(mc, p, null); return; } // menü kapandı
                if (tick < nextSellAction) return;
                for (int i = 0; i < menu.slots.size(); i++) {
                    Slot slot = menu.slots.get(i);
                    if (!(slot.container instanceof Inventory)) continue;
                    if (slot.getContainerSlot() == swordSlot) continue; // kılıca dokunma
                    if (!isSellable(slot.getItem(), cfg)) continue;
                    mc.gameMode.handleContainerInput(menu.containerId, i, 0, ContainerInput.QUICK_MOVE, p);
                    soldStacks++;
                    nextSellAction = tick + 2 + random.nextInt(5); // insan gibi tek tek
                    return;
                }
                sellPhase = SellPhase.CLOSING;
                nextSellAction = tick + 8 + random.nextInt(15);
            }
            case CLOSING -> {
                if (tick < nextSellAction) return;
                if (mc.screen != null) mc.screen.onClose(); // ESC gibi kapat, satış olur
                totalSold += soldStacks;
                endSelling(mc, p, "Apex Mobs: " + soldStacks + " yığın satışa konuldu.");
            }
        }
    }

    // ================= Sipariş teslimi =================
    private enum OrderPhase { WAIT_LIST, WAIT_DELIVERY, MOVING, CLOSING, AFTER_CLOSE }
    private OrderPhase orderPhase;
    private long orderPhaseStart = 0, nextOrderAction = 0, noOrderUntil = 0;
    private int orderRounds = 0, deliveredStacks = 0;
    private ItemStack orderIcon = ItemStack.EMPTY;

    private static final java.util.regex.Pattern PRICE =
            java.util.regex.Pattern.compile("\\$\\s*([0-9]+(?:[.,][0-9]+)?)\\s*adet");

    /** Aynı tür item mi? (iksirlerde etkisi de aynı olmalı) */
    private static boolean sameKind(ItemStack a, ItemStack b) {
        if (a.isEmpty() || b.isEmpty() || a.getItem() != b.getItem()) return false;
        var pa = a.get(DataComponents.POTION_CONTENTS);
        var pb = b.get(DataComponents.POTION_CONTENTS);
        if (pa != null || pb != null) return pa != null && pb != null && java.util.Objects.equals(pa.potion(), pb.potion());
        return true;
    }

    private boolean isOrderable(ItemStack s, ApexMobsConfig cfg) {
        if (s.isEmpty()) return false;
        return cfg.orderItems.contains(BuiltInRegistries.ITEM.getKey(s.getItem()).getPath());
    }

    private boolean hasOrderable(LocalPlayer p, ApexMobsConfig cfg) {
        for (int i = 0; i < 36; i++) if (i != swordSlot && isOrderable(p.getInventory().getItem(i), cfg)) return true;
        return false;
    }

    private static String title(Minecraft mc) {
        return mc.screen == null ? "" : mc.screen.getTitle().getString().toLowerCase(java.util.Locale.ROOT);
    }

    private static String itemText(ItemStack s) {
        StringBuilder b = new StringBuilder(s.getHoverName().getString()).append('\n');
        var lore = s.get(DataComponents.LORE);
        if (lore != null) for (Component c : lore.lines()) b.append(c.getString()).append('\n');
        return b.toString().toLowerCase(java.util.Locale.ROOT);
    }

    private AbstractContainerMenu openMenu(Minecraft mc) {
        if (mc.screen instanceof AbstractContainerScreen<?> cs && !(mc.screen instanceof InventoryScreen)) return cs.getMenu();
        return null;
    }

    private void startOrders(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        releaseKeys(mc);
        if (eating) { p.getInventory().setSelectedSlot(swordSlot); eating = false; }
        lockedTarget = null;
        state = State.ORDERING;
        statusNote = "Siparişe teslim";
        orderPhase = OrderPhase.WAIT_LIST;
        orderPhaseStart = tick;
        deliveredStacks = 0;
        orderRounds++;
        p.connection.sendCommand(cfg.orderCommand);
    }

    /** Sipariş turu bitti: başka teslim edilecek varsa yeni tur, yoksa satışa geç. */
    private void finishOrderRound(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg, boolean foundOrder) {
        if (mc.screen != null) mc.screen.onClose();
        state = State.RUNNING;
        statusNote = "";
        if (!foundOrder) noOrderUntil = tick + 2400; // uygun sipariş yok: 2 dk sorma
        if (foundOrder && deliveredStacks > 0 && orderRounds < 4 && hasOrderable(p, cfg)) {
            nextSellAction = 0;
            startOrders(mc, p, cfg);
            return;
        }
        if (hasSellable(p, cfg)) { startSelling(mc, p, cfg); return; }
        sellCooldownUntil = tick + 200;
    }

    private void tickOrders(Minecraft mc, LocalPlayer p, ApexMobsConfig cfg) {
        AbstractContainerMenu menu = openMenu(mc);
        String t = title(mc);

        // Onay ekranı ne zaman gelirse gelsin: yeşile bas
        if (menu != null && t.contains("onay")) {
            if (tick < nextOrderAction) return;
            for (int i = 0; i < menu.slots.size(); i++) {
                Slot slot = menu.slots.get(i);
                if (slot.container instanceof Inventory) continue;
                String id = BuiltInRegistries.ITEM.getKey(slot.getItem().getItem()).getPath();
                if (id.contains("lime") || id.contains("green")) {
                    mc.gameMode.handleContainerInput(menu.containerId, i, 0, ContainerInput.PICKUP, p);
                    nextOrderAction = tick + 10 + random.nextInt(10);
                    orderPhase = OrderPhase.AFTER_CLOSE;
                    orderPhaseStart = tick;
                    return;
                }
            }
            nextOrderAction = tick + 10;
            return;
        }

        switch (orderPhase) {
            case WAIT_LIST -> {
                if (menu != null && t.contains("par") && !t.contains("teslim")) {
                    if (tick - orderPhaseStart < 8 + random.nextInt(8)) return; // menüye bir bak
                    // en yüksek fiyatlı, elimizde olan siparişi seç
                    int bestSlot = -1;
                    double bestPrice = -1;
                    StringBuilder seen = new StringBuilder();
                    for (int i = 0; i < menu.slots.size(); i++) {
                        Slot slot = menu.slots.get(i);
                        if (slot.container instanceof Inventory) continue;
                        ItemStack icon = slot.getItem();
                        if (icon.isEmpty()) continue;
                        String text = itemText(icon);
                        if (!text.contains("par") || !text.contains("teslim")) continue; // sipariş değil
                        String owner = orderOwnerOf(text);
                        boolean mine = cfg.orderOwner.isEmpty() || (owner != null && owner.equalsIgnoreCase(cfg.orderOwner));
                        boolean have = haveForOrder(p, cfg, icon);
                        seen.append(owner == null ? "?" : owner).append(':')
                                .append(BuiltInRegistries.ITEM.getKey(icon.getItem()).getPath())
                                .append(mine && !have ? "(sende yok)" : "").append("  ");
                        if (!mine || !have) continue;
                        double price = 0;
                        var m = PRICE.matcher(text);
                        if (m.find()) try { price = Double.parseDouble(m.group(1).replace(',', '.')); } catch (Exception ignored) {}
                        if (price > bestPrice) { bestPrice = price; bestSlot = i; }
                    }
                    if (bestSlot < 0) {
                        msg(p, Component.literal("Apex Mobs: uygun sipariş yok. Gördüklerim: "
                                + (seen.length() == 0 ? "hiç sipariş" : seen.toString().trim())).withStyle(ChatFormatting.GRAY));
                        finishOrderRound(mc, p, cfg, false);
                        return;
                    }
                    orderIcon = menu.slots.get(bestSlot).getItem().copy();
                    mc.gameMode.handleContainerInput(menu.containerId, bestSlot, 0, ContainerInput.PICKUP, p);
                    orderPhase = OrderPhase.WAIT_DELIVERY;
                    orderPhaseStart = tick;
                } else if (tick - orderPhaseStart > 100) {
                    msg(p, Component.literal("Apex Mobs: /" + cfg.orderCommand + " menüsü açılmadı.").withStyle(ChatFormatting.RED));
                    finishOrderRound(mc, p, cfg, false);
                }
            }
            case WAIT_DELIVERY -> {
                if (menu != null && t.contains("teslim")) {
                    orderPhase = OrderPhase.MOVING;
                    nextOrderAction = tick + 5 + random.nextInt(8);
                } else if (tick - orderPhaseStart > 60) {
                    finishOrderRound(mc, p, cfg, false);
                }
            }
            case MOVING -> {
                if (menu == null) { finishOrderRound(mc, p, cfg, true); return; }
                if (tick < nextOrderAction) return;
                for (int i = 0; i < menu.slots.size(); i++) {
                    Slot slot = menu.slots.get(i);
                    if (!(slot.container instanceof Inventory)) continue;
                    if (slot.getContainerSlot() == swordSlot) continue;
                    ItemStack s = slot.getItem();
                    if (!isOrderable(s, cfg) || !sameKind(s, orderIcon)) continue;
                    mc.gameMode.handleContainerInput(menu.containerId, i, 0, ContainerInput.QUICK_MOVE, p);
                    deliveredStacks++;
                    nextOrderAction = tick + 2 + random.nextInt(5);
                    return;
                }
                orderPhase = OrderPhase.CLOSING;
                nextOrderAction = tick + 8 + random.nextInt(12);
            }
            case CLOSING -> {
                if (tick < nextOrderAction) return;
                if (mc.screen != null) mc.screen.onClose(); // ESC gibi kapat, teslim olur
                orderPhase = OrderPhase.AFTER_CLOSE;
                orderPhaseStart = tick;
                nextOrderAction = tick + 6;
            }
            case AFTER_CLOSE -> {
                // onay ekranı gelebilir (yukarıda), gelmezse turu bitir
                if (tick - orderPhaseStart > 30) {
                    msg(p, Component.literal("Apex Mobs: " + deliveredStacks + " yığın siparişe teslim edildi.").withStyle(ChatFormatting.AQUA));
                    finishOrderRound(mc, p, cfg, true);
                }
            }
        }
    }

    private static final java.util.regex.Pattern OWNER =
            java.util.regex.Pattern.compile("([a-z0-9_]{2,16})\\s+adl");

    /** "Alekkw adlı oyuncunun Siparişi" -> "alekkw" */
    private static String orderOwnerOf(String lowerText) {
        var m = OWNER.matcher(lowerText);
        return m.find() ? m.group(1) : null;
    }

    private boolean haveForOrder(LocalPlayer p, ApexMobsConfig cfg, ItemStack icon) {
        for (int i = 0; i < 36; i++) {
            if (i == swordSlot) continue;
            ItemStack s = p.getInventory().getItem(i);
            if (isOrderable(s, cfg) && sameKind(s, icon)) return true;
        }
        return false;
    }
}
