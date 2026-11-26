package com.hai.selldonutsmp.modules;

import com.hai.selldonutsmp.SellDonutSMPAddon;
import meteordevelopment.meteorclient.events.entity.player.InteractBlockEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.state.property.Property;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Set;

/**
 * Hai Tran Rotate: dat block dung huong theo schematic Litematica ma khong can xoay dau.
 * Khi ban bam chuot phai de dat block, module tim huong nhin (yaw/pitch) de block dat ra
 * co trang thai giong schematic, gui huong do cho server roi dat, tat ca trong cung 1 tick.
 * Module chi chen vao viec DAT block, khong dung gi den viec PHA block.
 */
public class AutoRotateModule extends Module {
    private record Solution(float yaw, float pitch, BlockHitResult hit) {}

    private static final float[] YAWS = {0f, 90f, 180f, -90f};
    private static final float[] PITCHES = {0f, -90f, 90f};
    // Chi so sanh cac thuoc tinh phu thuoc vao huong dat (cac thuoc tinh khac do hang xom quyet dinh)
    private static final Set<String> RELEVANT = Set.of("facing", "half", "axis", "rotation", "type", "face", "orientation");

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> tryHalf = sgGeneral.add(new BoolSetting.Builder()
        .name("thu-nua-tren-nua-duoi")
        .description("Thu them vi tri cham o nua tren / nua duoi mat ben cua block (cau thang, slab, trapdoor...).")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> hotbarMessage = sgGeneral.add(new BoolSetting.Builder()
        .name("thong-bao-tren-hotbar")
        .description("Hien chu Hai Tran Rotate : Bat/Tat tren hotbar khi bat hoac tat module.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> debug = sgGeneral.add(new BoolSetting.Builder()
        .name("go-loi")
        .description("In ra huong tim duoc cho tung lan dat (de gui cho tac gia khi dat sai).")
        .defaultValue(false)
        .build()
    );

    private boolean placing = false; // true khi chinh module dang goi interactBlock (tranh de quy)

    public AutoRotateModule() {
        super(SellDonutSMPAddon.CATEGORY, "AutoRotate", "Dat block dung huong theo schematic Litematica ma khong can xoay dau.");
    }

    @Override
    public void onActivate() {
        placing = false;
        if (!litematicaPresent()) warning("Khong thay Litematica, AutoRotate se khong lam gi.");
        showHotbar(true);
    }

    @Override
    public void onDeactivate() {
        placing = false;
        showHotbar(false);
    }

    private void showHotbar(boolean on) {
        if (!hotbarMessage.get() || mc.player == null || mc.world == null || mc.inGameHud == null) return;
        Text text = Text.literal(on ? "Hai Tran Rotate : B\u1eadt" : "Hai Tran Rotate : T\u1eaft")
            .formatted(on ? Formatting.GREEN : Formatting.RED);
        mc.inGameHud.setOverlayMessage(text, false);
    }

    // ---------- Chen vao viec dat block ----------

    @EventHandler(priority = EventPriority.HIGH)
    private void onInteract(InteractBlockEvent event) {
        if (placing) return;
        if (mc.player == null || mc.world == null || mc.interactionManager == null || mc.currentScreen != null) return;

        Hand hand = event.hand;
        ItemStack stack = mc.player.getStackInHand(hand);
        if (!(stack.getItem() instanceof BlockItem blockItem)) return;

        World schematic = schematicWorld();
        if (schematic == null) return;

        BlockHitResult hit = event.result;
        ItemPlacementContext ctx = new ItemPlacementContext(mc.player, hand, stack, hit);
        if (!ctx.canPlace()) return;

        BlockPos pos = ctx.getBlockPos();
        BlockState target = schematic.getBlockState(pos);
        if (target.isAir() || target.getBlock() != blockItem.getBlock()) return;

        // Huong hien tai da cho ra dung trang thai -> dat binh thuong, khong can lam gi
        BlockState current = blockItem.getBlock().getPlacementState(ctx);
        if (current != null && matches(current, target)) return;

        Solution sol = solve(blockItem.getBlock(), stack, hand, hit, target);
        if (sol == null) {
            if (debug.get()) info("Khong tim duoc huong dat cho " + blockItem.getBlock().getName().getString().replace("%", "") + ".");
            return;
        }

        event.cancel(); // chan cu dat goc, tu dat voi huong dung
        if (debug.get()) info("Dat voi yaw " + sol.yaw() + ", pitch " + sol.pitch() + ".");

        Rotations.rotate(sol.yaw(), sol.pitch(), () -> {
            placing = true;
            try {
                if (mc.player == null || mc.interactionManager == null) return;
                ActionResult result = mc.interactionManager.interactBlock(mc.player, hand, sol.hit());
                if (result.isAccepted()) mc.player.swingHand(hand);
            } finally {
                placing = false;
            }
        });
    }

    // Thu cac huong nhin co ban (4 huong ngang x 3 muc ngang/len/xuong), moi huong gia lap dung ham dat block cua game
    private Solution solve(Block block, ItemStack stack, Hand hand, BlockHitResult hit, BlockState target) {
        float oldYaw = mc.player.getYaw();
        float oldPitch = mc.player.getPitch();

        double baseY = hit.getBlockPos().getY();
        boolean sideHit = hit.getSide().getAxis().isHorizontal();
        double[] ys = (tryHalf.get() && sideHit)
            ? new double[]{hit.getPos().y, baseY + 0.25, baseY + 0.75}
            : new double[]{hit.getPos().y};

        try {
            for (double y : ys) {
                BlockHitResult h = y == hit.getPos().y
                    ? hit
                    : new BlockHitResult(new Vec3d(hit.getPos().x, y, hit.getPos().z), hit.getSide(), hit.getBlockPos(), hit.isInsideBlock());

                for (float pitch : PITCHES) {
                    for (float yaw : YAWS) {
                        mc.player.setYaw(yaw);
                        mc.player.setPitch(pitch);

                        BlockState placed = block.getPlacementState(new ItemPlacementContext(mc.player, hand, stack, h));
                        if (placed != null && matches(placed, target)) return new Solution(yaw, pitch, h);
                    }
                }
            }
        } finally {
            mc.player.setYaw(oldYaw);
            mc.player.setPitch(oldPitch);
        }
        return null;
    }

    private boolean matches(BlockState placed, BlockState target) {
        for (Property<?> p : target.getProperties()) {
            if (!RELEVANT.contains(p.getName())) continue;
            if (!placed.contains(p)) return false;
            if (!placed.get(p).equals(target.get(p))) return false;
        }
        return true;
    }

    // ---------- Cau noi toi Litematica (dung reflection, khong can Litematica luc build) ----------

    private static boolean litematicaPresent() {
        try {
            Class.forName("fi.dy.masa.litematica.world.SchematicWorldHandler");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static World schematicWorld() {
        try {
            Class<?> c = Class.forName("fi.dy.masa.litematica.world.SchematicWorldHandler");

            for (Method m : c.getMethods()) {
                if (m.getName().equals("getSchematicWorld") && m.getParameterCount() == 0 && Modifier.isStatic(m.getModifiers())) {
                    return m.invoke(null) instanceof World w ? w : null;
                }
            }

            Method getInstance = c.getMethod("getInstance");
            Object instance = getInstance.invoke(null);
            Method get = instance.getClass().getMethod("getSchematicWorld");
            return get.invoke(instance) instanceof World w ? w : null;
        } catch (Throwable t) {
            return null;
        }
    }
}
