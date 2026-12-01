#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D BlockAtlas;
layout(location = 0) in vec2 blockUV;
layout(location = 1) in vec4 blockTint;
layout(location = 0) out vec4 fragColor;

void main() {
    vec4 material = texture(BlockAtlas, blockUV);
    if (material.a < 0.05) discard;
    fragColor = material * blockTint;
}
