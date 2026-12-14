package dev.asaul.litematicainventories;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.*;
import java.util.function.Consumer;

public final class ChestTrackerSearch {
    private record Bridge(Constructor<?> request, Method populate, Object context, Method invoke) {}

    private static final class Holder {
        private static final Bridge API = resolve();
    }

    private static Bridge resolve() {
        if (!FabricLoader.getInstance().isModLoaded("chesttracker")) return null;
        try {
            var request = Class.forName("red.jackf.whereisit.api.SearchRequest");
            var context =
                    Class.forName(
                            "red.jackf.whereisit.client.api.events.SearchRequestPopulator$Context");
            return new Bridge(
                    request.getConstructor(),
                    Class.forName("red.jackf.whereisit.client.api.events.SearchRequestPopulator")
                            .getMethod("addItemStack", Consumer.class, ItemStack.class, context),
                    context.getField("INVENTORY_PRECISE").get(null),
                    Class.forName("red.jackf.whereisit.client.api.events.SearchInvoker")
                            .getMethod("doSearch", request));
        } catch (ReflectiveOperationException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("StoragesPlus")
                    .warn("Chest Tracker search API is unavailable; search controls disabled", e);
            return null;
        }
    }

    public static boolean available() {
        return Holder.API != null;
    }

    public static boolean canSearch() {
        var c = Minecraft.getInstance();
        return available() && c.level != null && c.player != null;
    }

    public static boolean search(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !canSearch()) return false;
        var c = Minecraft.getInstance();
        var bridge = Holder.API;
        try {
            var request = bridge.request().newInstance();
            bridge.populate().invoke(null, request, stack.copy(), bridge.context());
            if (Boolean.TRUE.equals(bridge.invoke().invoke(null, request))) {
                c.setScreenAndShow(null);
                return true;
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("StoragesPlus")
                    .warn("Chest Tracker resource search failed", e);
        }
        c.player.sendOverlayMessage(Component.translatable("storage.chesttracker.unavailable"));
        return false;
    }

    private ChestTrackerSearch() {}
}
