package dev.asaul.litematicainventories;

public interface OrbitPreviewInput {
    SchematicCardQueue storages$queue();

    boolean storages$startOrbit(double x, double y);

    boolean storages$endOrbit();

    boolean storages$zoom(double x, double y, double amount);
}
