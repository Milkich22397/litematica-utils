package dev.asaul.litematicainventories;

import java.nio.file.Path;

/** Generates a static frame from the textured preview model when a file has no saved screenshot. */
public final class SchematicCardPreview {
    private static final int SIZE=192;

    public static int[] generate(Path file,int volume) {
        var model=OrbitSchematicModel.load(file,volume);
        return model==null?null:model.renderSmooth(SIZE,0.69,0.48,1);
    }

    private SchematicCardPreview() {}
}
