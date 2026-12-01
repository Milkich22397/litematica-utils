package dev.asaul.litematicainventories;

import fi.dy.masa.malilib.gui.MaLiLibIcons;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import net.minecraft.network.chat.Component;

// SEARCH использует один кадр атласа. У обычных кнопок малилибва три кадра для разных состояний
public final class ResourceSearchButton extends ButtonGeneric {
    public ResourceSearchButton(int x,int y,int height){super(x,y,20,height,"",MaLiLibIcons.SEARCH,Component.translatable("storage.chesttracker.search").getString());}
    @Override protected int getTextureOffset(boolean hovered){return 0;}
}
