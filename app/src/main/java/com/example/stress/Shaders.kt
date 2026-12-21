package com.example.stress

/** All GLSL sources. Shared uniforms (uWater) are declared with identical types/precision in both stages. */
object Shaders {
    val VS = """#version 300 es
precision highp float; precision highp int;
layout(location=0) in vec3 aPos; layout(location=1) in vec3 aNrm;
layout(location=2) in vec4 aOffAng; layout(location=3) in vec4 aScale; layout(location=4) in vec4 aCol;
uniform mat4 uVP; uniform float uTime; uniform int uFlat; uniform int uWater; uniform int uMove;
out vec3 vCol; out vec3 vN; out vec3 vW; out float vDepth;
void main(){
    vec3 p = aPos * aScale.xyz; vec3 n = aNrm;
    if (uFlat == 1) { p = vec3(p.x, p.z, -p.y); n = vec3(n.x, n.z, -n.y); }
    float a = aOffAng.w;
    if (uMove == 1) {
        float ph = fract(aOffAng.x * 0.1371 + aOffAng.z * 0.2113) * 6.2831;
        a += uTime * (0.4 + fract(ph * 3.1) * 0.9);
        p.y += sin(uTime * 2.0 + ph) * 0.12;
    }
    float c = cos(a), s = sin(a);
    p = vec3(c*p.x + s*p.z, p.y, -s*p.x + c*p.z);
    n = vec3(c*n.x + s*n.z, n.y, -s*n.x + c*n.z);
    vec3 w = p + aOffAng.xyz;
    if (uWater == 1) {
        float t = uTime;
        float h = sin(w.x*.8+t*1.5)*.5 + sin(w.z*.6+t*1.1)*.5 + sin((w.x+w.z)*1.3+t*2.0)*.25;
        float dx = .8*cos(w.x*.8+t*1.5)*.5 + 1.3*cos((w.x+w.z)*1.3+t*2.0)*.25;
        float dz = .6*cos(w.z*.6+t*1.1)*.5 + 1.3*cos((w.x+w.z)*1.3+t*2.0)*.25;
        w.y += h * .12;
        n = normalize(vec3(-dx*.3, 1.0, -dz*.3));
    }
    vCol = aCol.rgb; vN = n; vW = w;
    gl_Position = uVP * vec4(w, 1.0);
    vDepth = gl_Position.w;
}"""

    val FS = """#version 300 es
precision highp float; precision highp int; precision highp sampler2D; precision highp sampler2DArrayShadow;
in vec3 vCol; in vec3 vN; in vec3 vW; in float vDepth;
uniform sampler2DArrayShadow uShadow; uniform sampler2D uTex; uniform sampler2D uRefl;
uniform mat4 uLightVP[3]; uniform vec3 uSplits; uniform vec3 uBias;
uniform vec3 uLightDir; uniform vec3 uCam; uniform vec3 uFogCol; uniform float uFog; uniform vec2 uScreen;
uniform int uWater; uniform int uShadowOn; uniform int uCascades; uniform int uUseTex;
uniform int uHeavy; uniform int uClip; uniform int uReflOn;
uniform float uTexel; uniform float uClipH;
out vec4 o;

float shadow() {
    if (uShadowOn == 0) return 1.0;
    int ci = 0;
    if (uCascades > 1) { if (vDepth > uSplits.x) ci = 1; if (vDepth > uSplits.y) ci = 2; }
    vec4 sc = uLightVP[ci] * vec4(vW, 1.0);
    vec3 pc = sc.xyz / sc.w * 0.5 + 0.5;
    if (pc.z > 1.0 || pc.x < 0.0 || pc.x > 1.0 || pc.y < 0.0 || pc.y > 1.0) return 1.0;
    float bias = uBias.x; if (ci == 1) bias = uBias.y; if (ci == 2) bias = uBias.z;
    float s = 0.0;
    for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++)
        s += texture(uShadow, vec4(pc.xy + vec2(float(i), float(j)) * uTexel, float(ci), pc.z - bias));
    return s / 9.0;
}

vec3 tex3(vec3 n) {
    vec3 w = pow(abs(n), vec3(4.0));
    w /= (w.x + w.y + w.z + 1e-4);
    vec3 a = texture(uTex, vW.zy * 0.35).rgb;
    vec3 b = texture(uTex, vW.xz * 0.35).rgb;
    vec3 c = texture(uTex, vW.xy * 0.35).rgb;
    return a * w.x + b * w.y + c * w.z;
}

void main(){
    if (uClip == 1 && vW.y < uClipH) discard;
    vec3 n = normalize(vN);
    vec3 col = vCol;
    if (uUseTex == 1 && uWater == 0) col *= mix(vec3(1.0), tex3(n) * 1.35, 0.8);
    float d = max(dot(n, uLightDir), 0.0);
    float sh = shadow();
    vec3 c = col * (.3 + .7 * d * sh);
    float a = 1.0;
    float dist = length(uCam - vW);
    if (uWater == 1) {
        vec3 v = normalize(uCam - vW); vec3 h = normalize(v + uLightDir);
        float f = pow(1.0 - max(dot(n, v), 0.0), 3.0);
        float sp = pow(max(dot(n, h), 0.0), 80.0) * sh;
        vec3 skyc = vec3(.55, .7, .9); float k = f * .6;
        if (uReflOn == 1) {
            vec2 uv = gl_FragCoord.xy / uScreen + n.xz * 0.04;
            skyc = textureLod(uRefl, clamp(uv, 0.001, 0.999), 0.0).rgb;
            k = mix(.25, .9, f);
        }
        c = mix(vCol * (.5 + .5 * sh), skyc, k) + vec3(sp);
        a = mix(.75, .95, f);
    }
    if (uHeavy > 0) {
        float acc = 0.0;
        for (int i = 0; i < uHeavy; i++) acc = fract(sin(acc * 12.9898 + vW.x * 3.1 + float(i)) * 43758.5453 + vW.z);
        c += acc * 0.0002;
    }
    if (uFog > 0.0) c = mix(c, uFogCol, clamp(1.0 - exp(-dist * uFog), 0.0, 1.0));
    o = vec4(c, a);
}"""

    val SKY_VS = """#version 300 es
out vec2 vNdc;
void main(){
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    vNdc = p * 2.0 - 1.0;
    gl_Position = vec4(vNdc, 1.0, 1.0);
}"""

    val SKY_FS = """#version 300 es
precision highp float; precision highp int;
in vec2 vNdc;
uniform mat4 uInvVP; uniform vec3 uCam; uniform vec3 uTop; uniform vec3 uHor; uniform vec3 uLightDir; uniform int uStars;
out vec4 o;
void main(){
    vec4 w = uInvVP * vec4(vNdc, 1.0, 1.0);
    vec3 dir = normalize(w.xyz / w.w - uCam);
    vec3 c = mix(uHor, uTop, pow(clamp(dir.y, 0.0, 1.0), 0.6));
    if (dir.y < 0.0) c = mix(uHor, uHor * 0.6, clamp(-dir.y * 3.0, 0.0, 1.0));
    if (uStars == 1) {
        vec3 g = floor(dir * 220.0);
        float h = fract(sin(dot(g, vec3(12.9898, 78.233, 37.719))) * 43758.5453);
        vec3 f = fract(dir * 220.0) - 0.5;
        if (h > 0.996 && dot(f, f) < 0.12) c += vec3(0.8 + 0.2 * h) * (h - 0.996) * 250.0;
    } else {
        float sd = max(dot(dir, normalize(uLightDir)), 0.0);
        c += vec3(1.0, 0.9, 0.7) * (pow(sd, 600.0) * 2.0 + pow(sd, 12.0) * 0.15);
    }
    o = vec4(c, 1.0);
}"""

    val POST_VS = """#version 300 es
out vec2 vUV;
void main(){
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    vUV = p;
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}"""

    val POST_FS = """#version 300 es
precision highp float; precision highp int; precision highp sampler2D;
in vec2 vUV;
uniform sampler2D uTex0; uniform sampler2D uTex1;
uniform int uMode; uniform vec2 uDir; uniform float uThresh; uniform float uBloomK;
out vec4 o;
void main(){
    if (uMode == 0) {
        vec3 c = texture(uTex0, vUV).rgb;
        float l = dot(c, vec3(.299, .587, .114));
        o = vec4(c * smoothstep(uThresh, uThresh + 0.25, l), 1.0);
    } else if (uMode == 1) {
        float w[5] = float[5](0.2270270270, 0.1945945946, 0.1216216216, 0.0540540541, 0.0162162162);
        vec3 c = texture(uTex0, vUV).rgb * w[0];
        for (int i = 1; i < 5; i++) {
            c += texture(uTex0, vUV + uDir * float(i)).rgb * w[i];
            c += texture(uTex0, vUV - uDir * float(i)).rgb * w[i];
        }
        o = vec4(c, 1.0);
    } else {
        vec3 c = texture(uTex0, vUV).rgb + texture(uTex1, vUV).rgb * uBloomK;
        o = vec4(c, 1.0);
    }
}"""

    val PART_VS = """#version 300 es
precision highp float; precision highp int;
layout(location=0) in vec4 aPosLife;
layout(location=1) in vec4 aVel;
uniform mat4 uVP; uniform vec3 uRight; uniform vec3 uUp; uniform float uTime;
uniform int uMode; uniform float uSize; uniform float uSpread; uniform float uTop;
out vec2 vUV; out vec4 vColor;
float hash(float n){ return fract(sin(n * 12.9898) * 43758.5453); }
void main(){
    vec2 q = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0;
    vec3 pos; float life;
    float id = float(gl_InstanceID);
    if (uMode == 0) {
        float ph = hash(id * 1.31);
        float sp = 0.3 + hash(id * 7.7) * 0.7;
        float tt = fract(uTime * sp * 0.15 + ph);
        pos = vec3((hash(id) - 0.5) * 2.0 * uSpread, 0.3 + tt * uTop, (hash(id + 3.1) - 0.5) * 2.0 * uSpread);
        pos.x += sin(uTime * 0.7 + id) * 0.6;
        life = 1.0 - tt;
    } else {
        pos = aPosLife.xyz; life = aPosLife.w;
    }
    vColor = vec4(mix(vec3(1.0, 0.45, 0.1), vec3(0.2, 0.5, 1.0), hash(id * 2.7)), life);
    vec3 wp = pos + (uRight * q.x + uUp * q.y) * uSize;
    vUV = q;
    gl_Position = uVP * vec4(wp, 1.0);
}"""

    val PART_FS = """#version 300 es
precision highp float; precision highp int;
in vec2 vUV; in vec4 vColor;
out vec4 o;
void main(){
    float d = dot(vUV, vUV);
    if (d > 1.0) discard;
    float a = (1.0 - d) * vColor.a * 0.6;
    o = vec4(vColor.rgb * a, a);
}"""

    val COMP = """#version 310 es
layout(local_size_x = 128) in;
layout(std430, binding = 0) buffer P { vec4 d[]; };
uniform float uDt; uniform float uTime; uniform float uSpread; uniform float uTop; uniform int uCount;
uint hashu(uint x){ x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; x ^= x >> 16; return x; }
float rnd(uint s){ return float(hashu(s) & 0xFFFFFFu) / 16777215.0; }
void main(){
    uint i = gl_GlobalInvocationID.x;
    if (i >= uint(uCount)) return;
    vec4 p = d[2u * i]; vec4 v = d[2u * i + 1u];
    p.w -= uDt * 0.2;
    if (p.w <= 0.0) {
        uint s = i * 1664525u + uint(uTime * 1000.0);
        p = vec4((rnd(s) - 0.5) * 2.0 * uSpread, 0.5, (rnd(s + 1u) - 0.5) * 2.0 * uSpread, 0.6 + rnd(s + 2u) * 0.4);
        v = vec4((rnd(s + 3u) - 0.5) * 4.0, 6.0 + rnd(s + 4u) * uTop * 0.5, (rnd(s + 5u) - 0.5) * 4.0, 0.0);
    }
    v.y -= 9.8 * uDt * 0.5;
    p.xyz += v.xyz * uDt;
    if (p.y < 0.2) { p.y = 0.2; v.y *= -0.6; }
    d[2u * i] = p; d[2u * i + 1u] = v;
}"""
}
