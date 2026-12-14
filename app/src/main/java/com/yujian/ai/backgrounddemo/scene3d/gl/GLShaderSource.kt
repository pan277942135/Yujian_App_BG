package com.yujian.ai.backgrounddemo.scene3d.gl

/**
 * GLSL ES 3.00 shader sources for Water World V2 Round01 (real 3D geometry, no textures/light yet).
 * Kept as Kotlin string constants so the shader contract is unit-testable on JVM and compiles into
 * the APK without asset-path coupling. Actual compile/link happens on the GLES3 render thread.
 *
 * Round01 goal: prove real surface + floor geometry, depth buffer and camera parallax with a
 * neutral lambert-ish shade (no optical effects yet, per task §07.1).
 */

object GLShaderSource {

    /** Shared: Gerstner displacement matching CPU WaterSurfaceMesh math (single source of truth). */
    private const val GERSTNER_GLSL = """
const float PI = 3.141592653589793;
vec3 gerstnerDisplace(vec2 base, float t) {
    vec2 dirs[4];
    dirs[0]=normalize(vec2( 1.0, 0.35)); dirs[1]=normalize(vec2(-0.6, 1.0));
    dirs[2]=normalize(vec2( 0.3,-1.0)); dirs[3]=normalize(vec2(-1.0,-0.2));
    float steep[4]; steep[0]=0.28; steep[1]=0.20; steep[2]=0.14; steep[3]=0.10;
    float wl[4]; wl[0]=9.0; wl[1]=5.5; wl[2]=3.2; wl[3]=1.9;
    float spd[4]; spd[0]=1.4; spd[1]=1.9; spd[2]=2.6; spd[3]=3.3;
    float ph[4]; ph[0]=0.0; ph[1]=1.7; ph[2]=3.1; ph[3]=4.6;
    vec3 d = vec3(base.x, 4.0, base.y);
    for (int i=0;i<4;i++) {
        float k = 2.0*PI/wl[i];
        float omega = k*spd[i];
        float phase = k*dot(dirs[i], base) - omega*t + ph[i];
        float a = min(steep[i]/k, wl[i]/(2.0*PI));
        d.x += dirs[i].x*a*cos(phase)*0.35;
        d.z += dirs[i].y*a*cos(phase)*0.35;
        d.y += a*sin(phase);
    }
    return d;
}
"""

    val SURFACE_VERTEX = """
#version 300 es
precision highp float;
layout(location=0) in vec3 aPosition;   // base grid position (x, baseY, z); xz used
layout(location=1) in vec3 aNormal;
layout(location=2) in vec2 aUv;
uniform mat4 uViewProj;
uniform mat4 uModel;
uniform float uTime;
uniform int uDeform;                    // 1 = Gerstner displacement, 0 = static (floor)
out vec3 vWorldPos;
out vec3 vNormal;
out vec2 vUv;
$GERSTNER_GLSL
void main() {
    vec3 pos = uDeform == 1 ? gerstnerDisplace(aPosition.xz, uTime) : (uModel * vec4(aPosition,1.0)).xyz;
    vec3 n = aNormal;
    if (uDeform == 1) {
        float e = 0.05;
        vec3 px = gerstnerDisplace(aPosition.xz + vec2(e,0.0), uTime);
        vec3 mx = gerstnerDisplace(aPosition.xz - vec2(e,0.0), uTime);
        vec3 pz = gerstnerDisplace(aPosition.xz + vec2(0.0,e), uTime);
        vec3 mz = gerstnerDisplace(aPosition.xz - vec2(0.0,e), uTime);
        n = normalize(cross(pz-mz, px-mx));
        if (n.y < 0.0) n = -n;
    } else {
        n = normalize(mat3(uModel) * n);
    }
    vWorldPos = pos;
    vNormal = n;
    vUv = aUv;
    gl_Position = uViewProj * vec4(pos, 1.0);
}
""".trimIndent()

    val DEPTH_FRAGMENT = """
#version 300 es
precision highp float;
in vec3 vWorldPos;
in vec3 vNormal;
in vec2 vUv;
uniform int uDebugMode;   // 0 = neutral shade, 1 = linear depth viz, 2 = normal viz, 3 = wireframe tint
uniform float uNear;
uniform float uFar;
uniform vec3 uBaseColor;
out vec4 fragColor;
void main() {
    vec3 color = uBaseColor;
    if (uDebugMode == 1) {
        float d = gl_FragCoord.z * 2.0 - 1.0;
        float linear = (2.0*uNear*uFar)/(uFar+uNear - d*(uFar-uNear));
        color = vec3(clamp(linear/uFar, 0.0, 1.0));
    } else if (uDebugMode == 2) {
        color = normalize(vNormal)*0.5 + 0.5;
    } else if (uDebugMode == 3) {
        color = uBaseColor * 0.7;
    } else {
        float ndl = clamp(dot(normalize(vNormal), normalize(vec3(0.6,0.8,0.3))), 0.0, 1.0);
        color = uBaseColor * (0.45 + 0.55*ndl);
    }
    fragColor = vec4(color, 1.0);
}
""".trimIndent()

    /** Wireframe mode uses the same vertex shader, drawn with GL_LINES from an edge index buffer. */
    val SURFACE_EDGE_FRAGMENT = """
#version 300 es
precision highp float;
out vec4 fragColor;
void main() { fragColor = vec4(0.05, 0.95, 1.0, 1.0); }
""".trimIndent()

    /** Shader source contract (strings the task's GLSL check can assert on). */
    fun contractReport(): Map<String, String> = mapOf(
        "surface_vertex" to "version=${SURFACE_VERTEX.contains("#version 300 es")}, gerstner=${SURFACE_VERTEX.contains("gerstnerDisplace")}, viewProj=${SURFACE_VERTEX.contains("uViewProj")}",
        "fragment" to "depthViz=${DEPTH_FRAGMENT.contains("uDebugMode")}, linearDepth=${DEPTH_FRAGMENT.contains("2.0*uNear*uFar")}",
    )
}
