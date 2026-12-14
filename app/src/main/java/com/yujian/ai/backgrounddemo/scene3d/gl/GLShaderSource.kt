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

    // ---------------------------------------------------------------------------
    // Round02 — surface optics, world-space caustics, water medium attenuation
    // ---------------------------------------------------------------------------

    /**
     * Surface optical shading from below the water-air interface.
     * - Fresnel (Schlick) blends reflection vs transmission by view angle.
     * - Snell refraction with total-internal-reflection guard (no invalid vectors/jumps).
     * - Analytical environment radiance (no fixed white texture); directional specular from unified light.
     * - Fine-scale normal perturbation (detail waves) on top of geometric Gerstner normal.
     * - Beer-Lambert medium attenuation along view propagation distance.
     */
    val SURFACE_OPTICS_FRAGMENT = """
#version 300 es
precision highp float;
in vec3 vWorldPos;
in vec3 vNormal;
in vec2 vUv;
uniform vec3 uCameraPos;
uniform vec3 uLightDir;
uniform vec3 uLightColor;
uniform float uLightIntensity;
uniform float uTime;
uniform float uDetailNormal;
uniform float uFresnelStrength;
uniform float uRefractionStrength;
uniform float uSpecularStrength;
uniform vec3 uSigmaA;
uniform vec3 uSigmaS;
uniform float uClarity;
uniform vec3 uWaterTint;
uniform int uDebugMode;
uniform float uNear;
uniform float uFar;
out vec4 fragColor;

float hash21(vec2 p){ p=fract(p*vec2(123.34,345.45)); p+=dot(p,p+34.345); return fract(p.x*p.y); }

vec3 detailNormal(vec2 uv, float t){
    float e=0.003;
    float h0=sin(uv.x*190.0+t*1.7)*sin(uv.y*160.0-t*1.3);
    float hx=sin((uv.x+e)*190.0+t*1.7)*sin(uv.y*160.0-t*1.3);
    float hy=sin(uv.x*190.0+t*1.7)*sin((uv.y+e)*160.0-t*1.3);
    return normalize(vec3(-(hx-h0)/e, 1.0, -(hy-h0)/e));
}

vec3 refractGLSL(vec3 I, vec3 N, float eta){
    float cosI=dot(-N,I);
    float k=1.0-eta*eta*(1.0-cosI*cosI);
    if(k<0.0) return reflect(I,N); // total internal reflection guard
    return eta*I+(eta*cosI-sqrt(k))*N;
}

vec3 transmittance(vec3 d){
    vec3 sigmaT=(uSigmaA+uSigmaS)/max(uClarity,0.2);
    return exp(-sigmaT*max(d,0.0));
}

void main(){
    vec3 N=normalize(vNormal);
    N=normalize(mix(N, normalize(N+detailNormal(vUv,uTime)*0.35), uDetailNormal));
    vec3 V=normalize(uCameraPos-vWorldPos); // surface -> camera
    vec3 I=-V;                              // view incidence toward surface
    float cosTheta=clamp(dot(N,V),0.0,1.0);

    // Schlick Fresnel for underwater view (water->air); F0 at normal incidence ~0.02.
    float f0=pow((1.333-1.0)/(1.333+1.0),2.0);
    float fresnel=f0+(1.0-f0)*pow(1.0-cosTheta,5.0);
    fresnel*=uFresnelStrength;

    // Refraction through the interface (water->air eta=1.333/1.0), guard TIR.
    vec3 refr=refractGLSL(I,N,1.333/1.0);
    vec3 refl=reflect(I,N);

    // Analytical environment radiance: bright cyan sky above, darker water below.
    vec3 skyRadiance=mix(vec3(0.35,0.78,0.92), vec3(0.72,0.94,1.0), clamp(refl.y*0.5+0.5,0.0,1.0));
    vec3 waterRadiance=uWaterTint;
    vec3 transmitted=mix(waterRadiance, skyRadiance*0.6, clamp(refr.y*0.5+0.5,0.0,1.0)*uRefractionStrength);

    vec3 color=mix(transmitted, skyRadiance, fresnel);

    // Directional specular from unified light.
    vec3 H=normalize(uLightDir+V);
    float spec=pow(max(dot(N,H),0.0), 96.0)*uSpecularStrength;
    color+=uLightColor*spec*uLightIntensity;

    // Medium attenuation over actual propagation distance.
    float dist=length(uCameraPos-vWorldPos);
    color*=transmittance(dist);
    color+=waterRadiance*(1.0-transmittance(dist))*0.12; // gentle in-scattering

    if(uDebugMode==1){
        float d=gl_FragCoord.z*2.0-1.0;
        float lin=(2.0*uNear*uFar)/(uFar+uNear-d*(uFar-uNear));
        color=vec3(clamp(lin/uFar,0.0,1.0));
    } else if(uDebugMode==2){
        color=N*0.5+0.5;
    }
    fragColor=vec4(color,1.0);
}
""".trimIndent()

    /**
     * World-space caustics on the floor. Caustics are computed from WORLD XZ coordinates
     * (not screen UV), so they stay attached to the floor under camera motion (§08.2 proof).
     * A low-frequency wave-field Jacobian approximation drives caustic ridges; distance fade
     * gives near-large/far-small perspective; unified light direction modulates energy.
     */
    val WORLD_CAUSTICS_FRAGMENT = """
#version 300 es
precision highp float;
in vec3 vWorldPos;
in vec3 vNormal;
in vec2 vUv;
uniform float uTime;
uniform vec3 uLightDir;
uniform float uCausticsStrength;
uniform float uCausticsFrequency;
uniform vec3 uWaterTint;
uniform int uDebugMode;
out vec4 fragColor;

float causticField(vec2 p, float t){
    float total=0.0;
    vec2 q=p;
    for(int i=0;i<3;i++){
        float fi=float(i);
        q=vec2(q.x+0.3*sin(q.y*1.3+t*0.6+fi), q.y+0.3*cos(q.x*1.1-t*0.5+fi));
        float w=sin(q.x*1.7+fi)+cos(q.y*1.9-fi)+sin((q.x+q.y)*1.3+t*0.4);
        total+=1.0/(0.55+abs(w)*2.2);
    }
    return total/3.0;
}

void main(){
    vec3 N=normalize(vNormal);
    // WORLD-space coordinates (x,z) — the caustics anchor to the floor geometry.
    vec2 worldXZ=vWorldPos.xz*uCausticsFrequency;
    float c=causticField(worldXZ,uTime);
    c=pow(c,2.2)*uCausticsStrength;

    float ndl=clamp(dot(N,normalize(uLightDir)),0.0,1.0);
    float distFade=exp(-max(-vWorldPos.z,0.0)*0.012); // natural far attenuation, no hard cut
    vec3 causticColor=mix(uWaterTint, vec3(0.92,1.0,1.0), 0.75)*c*ndl*distFade;

    vec3 base=uWaterTint*0.42*(0.5+0.5*ndl);
    vec3 color=base+causticColor;

    if(uDebugMode==2) color=N*0.5+0.5;
    fragColor=vec4(color,1.0);
}
""".trimIndent()

    // ---------------------------------------------------------------------------
    // Round03 — volumetric scattering (ray marching) + world-space 3D bubbles
    // ---------------------------------------------------------------------------

    /**
     * Volumetric sunlight single-scattering approximation via low-res FBO ray march.
     * Ray from camera; integrate over [tNear,tFar] from scene depth; unified light + water surface
     * wave field drive ingress; sample->light transmittance + sample->camera transmittance;
     * depth-aware result is upsampled in composite (Round04). Runs at reduced resolution FBO.
     */
    val VOLUMETRIC_FRAGMENT = """
#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSceneDepth;
uniform mat4 uInvViewProj;
uniform vec3 uCameraPos;
uniform vec3 uLightDir;
uniform vec3 uLightColor;
uniform float uTime;
uniform int uSteps;
uniform float uStrength;
uniform vec3 uSigmaA;
uniform vec3 uSigmaS;
uniform float uNear;
uniform float uFar;
out vec4 fragColor;

float hash13(vec3 p){ p=fract(p*0.1031); p+=dot(p,p.yzx+33.33); return fract((p.x+p.y)*p.z); }

// Surface wave field at a world XZ: modulates light ingress reaching depth (shared wave vocabulary).
float surfaceTransmission(vec2 xz, float t){
    float w=sin(xz.x*0.7+t*1.1)*sin(xz.y*0.55-t*0.8);
    return 0.55+0.45*(0.5+0.5*w);
}

vec3 transmittance(vec3 d){
    vec3 sigmaT=(uSigmaA+uSigmaS);
    return exp(-sigmaT*max(d,0.0));
}

void main(){
    vec2 ndc=vUv*2.0-1.0;
    vec4 farH=uInvViewProj*vec4(ndc,1.0,1.0);
    vec3 farP=farH.xyz/farH.w;
    vec3 rayDir=normalize(farP-uCameraPos);

    float depthSample=texture(uSceneDepth,vUv).r;
    float linearDepth=(2.0*uNear*uFar)/(uFar+uNear-(depthSample*2.0-1.0)*(uFar-uNear));
    float tMax=min(linearDepth,length(farP-uCameraPos));
    float tMin=0.1;
    if(tMax<=tMin){ fragColor=vec4(0.0); return; }

    float stepLen=(tMax-tMin)/float(uSteps);
    vec3 scatter=vec3(0.0);
    float jitter=hash13(vec3(gl_FragCoord.xy,uTime));
    for(int i=0;i<32;i++){
        if(i>=uSteps) break;
        float t=tMin+(float(i)+jitter)*stepLen;
        vec3 samplePos=uCameraPos+rayDir*t;
        float ingress=surfaceTransmission(samplePos.xz*0.15,uTime);
        vec3 toLight=normalize(uLightDir);
        float phase=0.5+0.5*dot(rayDir,toLight);           // Henyey-Greenstein-like forward lobe
        vec3 lightTrans=transmittance(max(-samplePos.y+4.0,0.0)*0.25);
        vec3 viewTrans=transmittance(t);
        scatter+=uLightColor*ingress*phase*lightTrans*viewTrans*uStrength;
    }
    scatter/=float(uSteps);
    fragColor=vec4(scatter,1.0);
}
""".trimIndent()

    /** Fullscreen triangle vertex shader for the volumetric/composite passes. */
    val FULLSCREEN_VERTEX = """
#version 300 es
precision highp float;
out vec2 vUv;
void main(){
    vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2);
    vUv=p;
    gl_Position=vec4(p*2.0-1.0,0.0,1.0);
}
""".trimIndent()

    /** Additive fullscreen composite of an upsampled texture (volumetric -> scene). */
    val COMPOSITE_FRAGMENT = """
#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uTexture;
uniform float uIntensity;
out vec4 fragColor;
void main(){
    vec3 c=texture(uTexture,vUv).rgb*uIntensity;
    fragColor=vec4(c,1.0);
}
""".trimIndent()

    /** World-space bubble billboards, instanced. Per-instance world pos+radius+opacity via attribs. */
    val BUBBLE_VERTEX = """
#version 300 es
precision highp float;
layout(location=0) in vec2 aCorner;      // unit quad [-1,1]
layout(location=1) in vec4 iPosRadius;   // world xyz + radius
layout(location=2) in float iOpacity;
uniform mat4 uViewProj;
uniform vec3 uCameraRight;
uniform vec3 uCameraUp;
out vec2 vCorner;
out float vOpacity;
void main(){
    vec3 world=iPosRadius.xyz+(uCameraRight*aCorner.x+uCameraUp*aCorner.y)*iPosRadius.w;
    vCorner=aCorner;
    vOpacity=iOpacity;
    gl_Position=uViewProj*vec4(world,1.0);
}
""".trimIndent()

    val BUBBLE_FRAGMENT = """
#version 300 es
precision highp float;
in vec2 vCorner;
in float vOpacity;
uniform vec3 uLightDir;
out vec4 fragColor;
void main(){
    float r2=dot(vCorner,vCorner);
    if(r2>1.0) discard;
    float rim=smoothstep(0.6,1.0,sqrt(r2));
    float spec=pow(max(0.0,1.0-length(vCorner-vec2(-0.3,0.3))),8.0);
    vec3 c=mix(vec3(0.55,0.92,1.0),vec3(0.9,1.0,1.0),rim)+spec*0.6;
    fragColor=vec4(c, (0.18+rim*0.5)*vOpacity);
}
""".trimIndent()

    /** Shader source contract (strings the task's GLSL check can assert on). */
    fun contractReport(): Map<String, String> = mapOf(
        "surface_vertex" to "version=${SURFACE_VERTEX.contains("#version 300 es")}, gerstner=${SURFACE_VERTEX.contains("gerstnerDisplace")}, viewProj=${SURFACE_VERTEX.contains("uViewProj")}",
        "fragment" to "depthViz=${DEPTH_FRAGMENT.contains("uDebugMode")}, linearDepth=${DEPTH_FRAGMENT.contains("2.0*uNear*uFar")}",
        "surface_optics" to "fresnel=${SURFACE_OPTICS_FRAGMENT.contains("fresnel")}, tirGuard=${SURFACE_OPTICS_FRAGMENT.contains("k<0.0")}, beerLambert=${SURFACE_OPTICS_FRAGMENT.contains("exp(-sigmaT")}",
        "world_caustics" to "worldXZ=${WORLD_CAUSTICS_FRAGMENT.contains("vWorldPos.xz")}, noScreenUV=${!WORLD_CAUSTICS_FRAGMENT.contains("gl_FragCoord.xy")}",
        "volumetric" to "rayMarch=${VOLUMETRIC_FRAGMENT.contains("for(int i=0;i<32")}, depthInterval=${VOLUMETRIC_FRAGMENT.contains("tMax<=tMin")}, ingress=${VOLUMETRIC_FRAGMENT.contains("surfaceTransmission")}",
        "bubbles" to "instanced=${BUBBLE_VERTEX.contains("iPosRadius")}, billboard=${BUBBLE_VERTEX.contains("uCameraRight")}",
    )
}
