#version 330
#extension GL_ARB_separate_shader_objects : require
layout(std140) uniform ComputeView {
    mat4 InvView;
    mat4 ViewProjection;
    vec4 ViewInfo;
    vec4 HistoryInfo;
    mat4 DepthInverse;
    vec4 FadeInfo;
    vec4 FadeUp;
};
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
uniform sampler2D Sampler3;
#include <nullspace:space_optics.glsl>
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;
void main() {
    vec4 c = texture(Sampler0, texCoord);
    float distance = spaceOpaqueDistance(Sampler2, DepthInverse, texCoord, ViewInfo.z > .5);
    vec4 optical = spaceOptics(Sampler1, Sampler2, DepthInverse, texCoord, distance,
                               int(HistoryInfo.z), ViewInfo.z > .5);
    vec3 linear = pow(c.rgb, vec3(2.2));
    vec3 L = optical.rgb / (1. + optical.rgb);
    vec3 lit = L + linear * optical.a;
    // Far terrain fades into what the sky drew behind it at this same pixel (Sampler3, before the terrain covered it): the ground
    // past the loaded terrain seen through the air, or the sky above the horizon. Distance is measured across the ground, as
    // vanilla measures its fog, so terrain straight below a high camera is not faded. Sky pixels are left alone.
    if (FadeInfo.y > FadeInfo.x && FadeInfo.y < 1e6 && distance < 999999.) {
        float z = texture(Sampler2, texCoord).r;
        vec4 q = DepthInverse * vec4(texCoord * 2. - 1., ViewInfo.z > .5 ? z : z * 2. - 1., 1.);
        vec3 position = q.xyz / q.w;
        float fade = smoothstep(FadeInfo.x, FadeInfo.y, length(position - FadeUp.xyz * dot(position, FadeUp.xyz)));
        if (fade > 0.) {
            vec3 behind = max(texture(Sampler3, texCoord).rgb, vec3(0));
            lit = mix(lit, behind / (1. + behind), fade);
        }
    }
    fragColor = vec4(pow(max(vec3(0), lit), vec3(1. / 2.2)), c.a);
}
