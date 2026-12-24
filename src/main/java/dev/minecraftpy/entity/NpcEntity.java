package dev.minecraftpy.entity;

import com.google.gson.JsonObject;
import dev.minecraftpy.ChunkLock;
import dev.minecraftpy.script.NpcAction;
import dev.minecraftpy.script.ScriptSession;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.concurrent.ConcurrentHashMap;

/** A worker NPC. It has no AI of its own: a Python script drives it through {@link NpcAction}s. */
public class NpcEntity extends PathfinderMob {
    /** Every loaded NPC on the server. */
    public static final Set<NpcEntity> REGISTRY = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private static final net.minecraft.network.syncher.EntityDataAccessor<String> SKIN =
            net.minecraft.network.syncher.SynchedEntityData.defineId(NpcEntity.class,
                    net.minecraft.network.syncher.EntityDataSerializers.STRING);

    @Override
    protected void defineSynchedData(net.minecraft.network.syncher.SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(SKIN, "");
    }

    public String getSkinName() { return getEntityData().get(SKIN); }
    public void setSkinName(String n) { getEntityData().set(SKIN, n == null ? "" : n); }

    /** Simulated hunger, 20 = full. Drops one point a minute; eat() refills it. Workers never take starvation damage. */
    private int foodLevel = 20;

    public int getFoodLevel() { return foodLevel; }

    /** Navigation speed multiplier: workers sprint (x1.3) while they have food, and sprinting burns it. */
    public double travelSpeed() { return foodLevel > 0 ? 1.3 : 1.0; }

    private double sprintDist, lastX, lastZ;

    private void sprintTick() {
        double dx = getX() - lastX, dz = getZ() - lastZ;
        lastX = getX();
        lastZ = getZ();
        boolean travelling = !getNavigation().isDone() && foodLevel > 0;
        if (isSprinting() != travelling) setSprinting(travelling);
        if (!travelling) return;
        sprintDist += Math.sqrt(dx * dx + dz * dz);
        if (sprintDist >= 30.0) { // one food point per 30 blocks sprinted
            sprintDist -= 30.0;
            foodLevel = Math.max(0, foodLevel - 1);
        }
    }

    /** Eat one matching food item from the inventory. Returns the item id, or null if there is none. */
    public String eatItem(java.util.List<net.minecraft.world.item.Item> candidates) {
        for (net.minecraft.world.item.Item it : candidates) {
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack st = inventory.getItem(i);
                if (st.isEmpty() || !st.is(it)) continue;
                var food = st.get(net.minecraft.core.component.DataComponents.FOOD);
                if (food == null) continue;
                dev.minecraftpy.script.Triggers.ate(this, st.copyWithCount(1));
                st.shrink(1);
                foodLevel = Math.min(20, foodLevel + food.nutrition());
                inventory.setChanged();
                return BuiltInRegistries.ITEM.getKey(it).toString();
            }
        }
        return null;
    }

    /** Messages from other workers (send / recv): {sender, text}. Not saved. */
    public final java.util.ArrayDeque<String[]> inbox = new java.util.ArrayDeque<>();

    public final SimpleContainer inventory = new SimpleContainer(36);
    private String scriptName = "";

    private record Pending(NpcAction action, Consumer<NpcAction> done) {}
    private Pending pending;

    public NpcEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
    }

    public static AttributeSupplier.Builder createNpcAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.3)
                .add(Attributes.ATTACK_DAMAGE, 1.0)
                .add(Attributes.ATTACK_KNOCKBACK, 0.0)
                .add(Attributes.FOLLOW_RANGE, 48.0);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
    }

    @Override
    public boolean removeWhenFarAway(double distanceSqr) {
        return false;
    }

    // ---------------------------------------------------------------- naming

    public void setNpcName(String name) {
        setCustomName(Component.literal(name));
        setCustomNameVisible(true);
        if (scriptName.isEmpty()) scriptName = "workers/" + name.toLowerCase();
    }

    public String getNpcName() {
        return getName().getString();
    }

    public String getScriptName() {
        return scriptName;
    }

    public void setScriptName(String name) {
        this.scriptName = name;
    }

    // ---------------------------------------------------------------- actions

    /** Starts a timed action. The callback runs on the server thread when it finishes (not if it is cancelled). */
    public boolean runAction(NpcAction action, Consumer<NpcAction> done) {
        if (pending != null) return false;
        pending = new Pending(action, done);
        return true;
    }

    private String sayText = "";
    private int sayUntil;

    /** Shows a speech bubble above the worker for a few seconds. */
    public void setSay(String msg) {
        sayText = msg == null ? "" : msg;
        sayUntil = tickCount + Math.min(240, 70 + sayText.length() * 3);
    }

    private int errLine;
    private String errMsg = "";

    public void setError(int line, String msg) { errLine = line; errMsg = msg; }

    public void clearError() { errLine = 0; errMsg = ""; }

    // lines the script has executed: the last one stays after the script stops, "ran" collects every line since the last UI sync
    private volatile int lastLine;
    private final Set<Integer> ran = ConcurrentHashMap.newKeySet();

    public void markLine(int l) {
        lastLine = l;
        if (ran.size() < 300) ran.add(l);
    }

    public void resetLines() {
        lastLine = 0;
        ran.clear();
    }

    public void cancelAction() {
        if (pending != null) {
            pending.action().cancel(this);
            pending = null;
        }
        getNavigation().stop();
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide()) return;
        if (pending != null) {
            Pending p = pending;
            boolean done;
            try {
                done = p.action().step(this);
            } catch (Exception e) {
                p.action().error = "internal error: " + e;
                done = true;
            }
            if (done) {
                pending = null;
                p.done().accept(p.action());
            }
        }
        if (ChunkLock.active() && tickCount % 5 == 0 && !ChunkLock.isUnlocked(getX(), getZ())) {
            Vec3 back = ChunkLock.clamp(position(), 1.0);
            cancelAction();
            teleportTo(back.x, back.y, back.z);
        }
        // the renderer shows the crouch pose only for Pose.CROUCHING, which mobs never get on their own
        if (isShiftKeyDown() && getPose() == net.minecraft.world.entity.Pose.STANDING) setPose(net.minecraft.world.entity.Pose.CROUCHING);
        else if (!isShiftKeyDown() && getPose() == net.minecraft.world.entity.Pose.CROUCHING) setPose(net.minecraft.world.entity.Pose.STANDING);
        if (tickCount % 1200 == 0 && foodLevel > 0) foodLevel--;
        sprintTick();
        ScriptSession.tickFor(this);
    }

    public boolean canReach(BlockPos pos) {
        return distanceToSqr(Vec3.atCenterOf(pos)) <= 36.0;
    }

    // ---------------------------------------------------------------- inventory

    public Map<String, Integer> inventoryCounts() {
        Map<String, Integer> out = new TreeMap<>();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack s = inventory.getItem(i);
            if (!s.isEmpty()) out.merge(BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), s.getCount(), Integer::sum);
        }
        return out;
    }

    /**
     * Equips the first carried item matching one of the candidates: armor goes to its armor slot (the previous piece returns to the
     * inventory), anything else is held in the main hand. Returns the item id, or null if nothing matches.
     */
    public String equipItem(java.util.List<net.minecraft.world.item.Item> candidates) {
        for (net.minecraft.world.item.Item it : candidates) {
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack st = inventory.getItem(i);
                if (st.isEmpty() || !st.is(it)) continue;
                var eq = st.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
                net.minecraft.world.entity.EquipmentSlot slot = eq != null ? eq.slot() : net.minecraft.world.entity.EquipmentSlot.MAINHAND;
                if (slot == net.minecraft.world.entity.EquipmentSlot.MAINHAND) {
                    setItemSlot(slot, st.copyWithCount(1)); // held; the stack stays in the inventory
                } else {
                    ItemStack one = st.split(1);
                    ItemStack old = getItemBySlot(slot);
                    setItemSlot(slot, one);
                    if (!old.isEmpty()) {
                        ItemStack rest = inventory.addItem(old);
                        if (!rest.isEmpty() && level() instanceof ServerLevel sl) spawnAtLocation(sl, rest);
                    }
                }
                return BuiltInRegistries.ITEM.getKey(it).toString();
            }
        }
        return null;
    }

    public com.google.gson.JsonObject inventoryJson() {
        com.google.gson.JsonObject o = new com.google.gson.JsonObject();
        o.addProperty("t", "inv");
        o.addProperty("id", getId());
        com.google.gson.JsonArray slots = new com.google.gson.JsonArray();
        for (int i = 0; i < inventory.getContainerSize(); i++) slots.add(stackJson(inventory.getItem(i)));
        o.add("slots", slots);
        com.google.gson.JsonArray eq = new com.google.gson.JsonArray();
        for (net.minecraft.world.entity.EquipmentSlot es : new net.minecraft.world.entity.EquipmentSlot[]{
                net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
                net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET,
                net.minecraft.world.entity.EquipmentSlot.MAINHAND, net.minecraft.world.entity.EquipmentSlot.OFFHAND}) {
            eq.add(stackJson(getItemBySlot(es)));
        }
        o.add("equip", eq);
        return o;
    }

    private static com.google.gson.JsonElement stackJson(ItemStack s) {
        if (s.isEmpty()) return com.google.gson.JsonNull.INSTANCE;
        com.google.gson.JsonArray a = new com.google.gson.JsonArray();
        a.add(BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
        a.add(s.getCount());
        a.add(s.getDamageValue());
        return a;
    }

    public String inventorySummary() {
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (var e : inventoryCounts().entrySet()) {
            if (shown++ == 6) {
                sb.append(", ...");
                break;
            }
            if (sb.length() > 0) sb.append(", ");
            sb.append(e.getKey().replace("minecraft:", "")).append(" x").append(e.getValue());
        }
        return sb.toString();
    }

    @Override
    protected void dropEquipment(ServerLevel level) {
        super.dropEquipment(level);
        Containers.dropContents(level, blockPosition(), inventory);
    }

    @Override
    public void die(DamageSource source) {
        ScriptSession.stopFor(this, "NPC died");
        super.die(source);
    }

    // ---------------------------------------------------------------- persistence

    @Override
    protected void addAdditionalSaveData(ValueOutput out) {
        super.addAdditionalSaveData(out);
        inventory.storeAsItemList(out.list("PyInv", ItemStack.OPTIONAL_CODEC));
        out.putString("PyScript", scriptName);
        out.putInt("PyFood", foodLevel);
        out.putString("PySkin", getSkinName());
    }

    @Override
    protected void readAdditionalSaveData(ValueInput in) {
        super.readAdditionalSaveData(in);
        inventory.fromItemList(in.listOrEmpty("PyInv", ItemStack.OPTIONAL_CODEC));
        scriptName = in.getStringOr("PyScript", "");
        foodLevel = in.getIntOr("PyFood", 20);
        setSkinName(in.getStringOr("PySkin", ""));
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("id", getId());
        o.addProperty("name", getNpcName());
        o.addProperty("script", scriptName);
        ScriptSession s = ScriptSession.of(this);
        o.addProperty("running", s != null && ScriptSession.isRunning(this));
        o.addProperty("line", s != null ? s.currentLine() : 0);
        o.addProperty("activity", s != null ? s.activity() : "");
        o.addProperty("last", lastLine);
        com.google.gson.JsonArray ranArr = new com.google.gson.JsonArray();
        for (Integer l : new java.util.ArrayList<>(ran)) { ranArr.add(l); ran.remove(l); }
        o.add("ran", ranArr);
        o.addProperty("err", errMsg);
        o.addProperty("errLine", errLine);
        o.addProperty("hp", getHealth());
        o.addProperty("say", tickCount < sayUntil ? sayText : "");
        o.addProperty("inv", inventorySummary());
        o.addProperty("x", getX());
        o.addProperty("y", getY());
        o.addProperty("z", getZ());
        return o;
    }
}
