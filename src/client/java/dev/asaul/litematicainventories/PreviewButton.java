package dev.asaul.litematicainventories;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class PreviewButton extends Button {
    PreviewButton(int x,int y,int width,int height,Component label,OnPress action) {
        super(x,y,width,height,label,action,DEFAULT_NARRATION);
    }

    @Override protected void extractContents(GuiGraphicsExtractor graphics,int mouseX,int mouseY,float delta) {
        int x=getX(),y=getY();
        InterfaceTheme.drawButton(graphics,x,y,getWidth(),getHeight(),active,active && isHoveredOrFocused());
        var font=Minecraft.getInstance().font;
        var label=getMessage();
        graphics.text(font,label,x+(getWidth()-font.width(label))/2,y+(getHeight()-font.lineHeight)/2+1,
                active?0xFFF4F4F4:0xFF888888,false);
    }
}
