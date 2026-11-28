package dev.asaul.litematicainventories;

/** Shared palette for the backgrounds, outlines and selection surfaces drawn by this addon. */
public final class InterfaceTheme {
    public static final int DEFAULT_RGB=0x181818;

    /** Apply the selected tint to a neutral ARGB tone, keeping its opacity and readable contrast. */
    public static int tone(int neutral) {
        int base=StorageSettings.INSTANCE.interfaceColor;
        int gray=neutral&255;
        return (neutral&0xFF000000) | channel(gray,base>>16)<<16
                | channel(gray,base>>8)<<8 | channel(gray,base);
    }

    private static int channel(int gray,int color) {
        return Math.clamp(gray+((color&255)-24)*56/231,0,255);
    }

    private InterfaceTheme() {}
}
