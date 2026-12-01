package dev.asaul.litematicainventories;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

// Подготовка данных и атласа идёт в клиентском потоке
public final class GhostItems {
    public static boolean extracting;
    private static final Set<GuiItemRenderState> ghosts=Collections.newSetFromMap(new WeakHashMap<>());
    public static void capture(GuiItemRenderState item){if(extracting)ghosts.add(item);}
    public static boolean contains(GuiItemRenderState item){return ghosts.contains(item);}
    private GhostItems(){}
}
