package dev.asaul.litematicainventories;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.world.level.storage.LevelResource;

import java.util.Locale;

public final class SessionContext {
    private SessionContext() {}

    private record Identity(
            java.lang.ref.WeakReference<Object> owner, String address, String profile, String id) {}

    private static volatile Identity last;

    public static String serverId(Minecraft c) {
        var local = c.getSingleplayerServer();
        var remote = c.getCurrentServer();
        Object owner = local != null ? local : remote;
        String address = local == null && remote != null ? remote.ip : null;
        String profile = StorageSettings.INSTANCE.namespace;
        Identity cached = last;
        if (owner != null
                && cached != null
                && cached.owner().get() == owner
                && java.util.Objects.equals(address, cached.address())
                && profile.equals(cached.profile())) return cached.id();
        String base;
        if (local != null)
            base = "save:" + local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        else if (address != null) {
            var a = ServerAddress.parseString(address);
            base = "server:[" + a.getHost().toLowerCase(Locale.ROOT) + "]:" + a.getPort();
        } else base = "unbound";
        String id = base + "|profile:" + profile;
        last = new Identity(new java.lang.ref.WeakReference<>(owner), address, profile, id);
        return id;
    }

    public static String dimensionId(Minecraft c) {
        return c.level == null ? "unknown" : c.level.dimension().identifier().toString();
    }
}
