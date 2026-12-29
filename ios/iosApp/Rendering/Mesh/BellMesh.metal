// SPDX-License-Identifier: LicenseRef-Mocha-1.0
#include <metal_stdlib>
using namespace metal;

// Port of Bell's MeshGrid/MeshScene/CoverTransforms/ShaderSource. Float4
// uniforms avoid shared-layout ambiguities between Swift SIMD and MSL.
struct MeshFrame {
    float4 viewport;    // Cover coordinates (x,y), real drawable size (z,w).
    float4 orbit;       // Orbit center (x,y), rotated/inverse-size basis (z,w).
    float4 layers;      // Base basis (x,y), inset basis (z,w).
    float4 tone;        // Album crossfade, sat multiplier, contrast, sat audio add.
    float4 shape;       // Lyrics blend, fold wave, geometry mix, pad in drawable px.
};

// Three small group reductions after newly loaded cover downsampling. No
// cover pixels or computed palette are read back by Swift.
kernel void bell_mesh_album_tone(texture2d<half, access::read> cover [[texture(0)]],
                                 device float4* result [[buffer(0)]],
                                 uint tid [[thread_index_in_threadgroup]]) {
    threadgroup float4 moments[64];
    threadgroup float4 counts[64];
    threadgroup float blues[64];
    uint width = cover.get_width();
    uint n = width * cover.get_height();
    float4 stats(0), bins(0);
    float blue = 0;
    for (uint i = tid; i < n; i += 64) {
        float3 rgb = float3(cover.read(uint2(i % width, i / width)).rgb);
        float y = dot(rgb, float3(0.2126f, 0.7152f, 0.0722f));
        float peak = max(rgb.x, max(rgb.y, rgb.z));
        stats += float4(y, y*y, peak, peak - min(rgb.x, min(rgb.y, rgb.z)));
        bins += float4(y > 0.6f, y < 0.15f, peak > 0.72f,
                       rgb.x > 0.72f && rgb.x - rgb.y > 0.20f && rgb.x - rgb.z > 0.15f);
        blue += float(rgb.z > 0.72f && rgb.z - rgb.x > 0.15f && rgb.z - rgb.y > 0.08f);
    }
    moments[tid] = stats;
    counts[tid] = bins;
    blues[tid] = blue;
    for (uint cross = 32; cross > 0; cross >>= 1) {
        threadgroup_barrier(mem_flags::mem_threadgroup);
        if (tid < cross) {
            moments[tid] += moments[tid + cross];
            counts[tid] += counts[tid + cross];
            blues[tid] += blues[tid + cross];
        }
    }
    if (tid != 0) return;
    float invN = 1.0f / float(max(n, 1u));
    float4 m = moments[0] * invN;
    float4 c = counts[0] * invN;
    float warm = saturate((c.w - 0.20f) / 0.40f);
    float cool = saturate((blues[0] * invN - 0.20f) / 0.45f);
    float color = m.w > 0.24f ? max(saturate((m.z - 0.55f) / 0.30f), saturate((c.z - 0.35f) / 0.45f)) : 0.0f;
    float contrast = c.y > 0.30f && c.x > 0.20f
        ? 0.75f * saturate((sqrt(max(0.0f, m.y - m.x*m.x)) - 0.20f) / 0.35f) : 0.0f;
    float exposure = max(max(saturate((m.x - 0.42f) / 0.38f), saturate((c.x - 0.35f) / 0.45f)),
                         max(max(warm, cool), max(color, contrast)));
    float dim = 0.35f + exposure * (0.22f + 0.07f * saturate((m.w - 0.16f) / 0.58f) + 0.02f * warm);
    result[0] = float4(min(dim, 0.60f - 0.12f * warm - 0.04f * cool),
                       1.0f - 0.03f * color - 0.20f * warm - 0.08f * cool, 0, 0);
}

static float4 basis(uint step) {
    float t = float(step % 8) * 0.125f;
    float u = 1.0f - t;
    return float4(u*u*u, 4.0f - 6.0f*t*t + 3.0f*t*t*t, 4.0f - 6.0f*u*u + 3.0f*u*u*u, t*t*t);
}

kernel void bell_mesh_grid(const device float4* control [[buffer(0)]],
                           device float4* points [[buffer(1)]],
                           uint2 at [[thread_position_in_grid]]) {
    if (any(at >= uint2(65))) return;
    float4 wX = basis(at.x), wY = basis(at.y);
    int2 cell = int2(at / 8);
    float4 v(0);
    for (int j = 0; j < 4; ++j) {
        int row = clamp(cell.y + j - 1, 0, 8);
        for (int i = 0; i < 4; ++i) {
            int col = clamp(cell.x + i - 1, 0, 8);
            v += control[row * 9 + col] * ((wX[i] * wY[j]) * (1.0f / 36.0f));
        }
    }
    points[at.y * 65 + at.x] = v;
}

static float2 rotate_uv(float2 p, float2 axes) {
    return float2(dot(p, float2(axes.x, -axes.y)), dot(p, axes.yx));
}

static float3 sample_art(texture2d<half, access::sample> texture, float2 p,
                         constant MeshFrame& f, float dim, float sat, float contrast) {
    constexpr sampler art(coord::normalized, address::mirrored_repeat, filter::linear);
    float2 uv = rotate_uv(p - f.orbit.xy, f.orbit.zw);
    float scrim = dim + 0.0076f;
    if (max(abs(uv.x), abs(uv.y)) > 0.5f) {
        uv = rotate_uv(p - float2(-0.25f, 0.15f), f.layers.zw);
        scrim = dim + 0.0152f;
        if (max(abs(uv.x), abs(uv.y)) > 0.5f) { uv = rotate_uv(p, f.layers.xy); scrim = dim; }
    }
    half4 cover = texture.sample(art, 0.5f - uv);
    float3 rgb = float3(cover.rgb) * (1.0f - scrim) + (1.0f - float(cover.a)) * (24.0f/255.0f);
    rgb = (rgb - 0.5f) * contrast + 0.5f;
    float luma = dot(rgb, float3(0.2126f,0.7152f,0.0722f));
    return clamp(mix(float3(luma), rgb, sat) * 0.905f + 0.095f, 0.0f, 1.0f);
}

kernel void bell_mesh_scene(texture2d<half, access::sample> current [[texture(0)]],
                            texture2d<half, access::sample> previous [[texture(1)]],
                            texture2d<half, access::write> target [[texture(2)]],
                            constant MeshFrame& f [[buffer(0)]],
                            const device float4* currentTone [[buffer(1)]],
                            const device float4* previousTone [[buffer(2)]],
                            uint2 at [[thread_position_in_grid]]) {
    uint2 size(target.get_width(), target.get_height());
    if (any(at >= size)) return;
    float2 inv = 1.0f / float2(size);
    float2 palette = mix(previousTone[0].xy, currentTone[0].xy, f.tone.x);
    float sat = palette.y * f.tone.y + f.tone.w;
    float3 rgb(0);
    // Original SceneBuffer rasterized at 4x then box-filtered the sixteen
    // subpixels. Fuse those samples in one compute pass, no CPU readback.
    for (uint y = 0; y < 4; ++y) {
        for (uint x = 0; x < 4; ++x) {
            float2 uv = (float2(at) + (float2(x,y) + 0.5f) * 0.25f) * inv;
            float2 p = (uv - 0.5f) * f.viewport.xy;
            float3 next = sample_art(current, p, f, palette.x, sat, f.tone.z);
            rgb += f.tone.x >= 1.0f ? next : mix(sample_art(previous,p,f,palette.x,sat,f.tone.z), next, f.tone.x);
        }
    }
    target.write(half4(half3(rgb * 0.0625f), 1.0h), at);
}

kernel void bell_mesh_gaussian(texture2d<half, access::read> source [[texture(0)]],
                               texture2d<half, access::write> output [[texture(1)]],
                               constant float* weights [[buffer(0)]],
                               constant uint2& settings [[buffer(1)]],
                               uint2 at [[thread_position_in_grid]]) {
    uint2 size(source.get_width(), source.get_height());
    if (any(at >= size)) return;
    bool horizontal = settings.y != 0;
    int pos = int(horizontal ? at.x : at.y);
    int limit = int(horizontal ? size.x : size.y) - 1;
    int radius = int(min(settings.x, 31u));
    float3 rgb(0);
    float weight = 0;
    for (int shift = max(-radius, -pos); shift <= min(radius, limit-pos); ++shift) {
        int coord = pos + shift;
        uint2 from = horizontal ? uint2(coord, at.y) : uint2(at.x, coord);
        float k = weights[abs(shift)];
        rgb += float3(source.read(from).rgb) * k;
        weight += k;
    }
    output.write(half4(half3(rgb / max(weight, 0.0001f)), 1.0h), at);
}

struct MeshVertex {
    float4 position [[position]];
    float2 uv;
};

vertex MeshVertex bell_mesh_vertex(uint id [[vertex_id]],
                                   const device float4* current [[buffer(0)]],
                                   const device float4* previous [[buffer(1)]],
                                   constant MeshFrame& f [[buffer(2)]]) {
    float2 uv = float2(id % 65, id / 65) * (1.0f / 64.0f);
    float4 shape = mix(previous[id], current[id], f.shape.z);
    float2 warped = mix(uv, mix(shape.xy, shape.zw, f.shape.y), f.shape.x);
    float2 size = f.viewport.zw;
    float2 p = (warped * (size + f.shape.w * 2.0f) - f.shape.w) / size;
    MeshVertex v;
    v.position = float4(2.0f * p.x - 1.0f, 1.0f - 2.0f * p.y, 0, 1);
    v.uv = uv;
    return v;
}

fragment half4 bell_mesh_fragment(MeshVertex v [[stage_in]],
                                  texture2d<half, access::sample> scene [[texture(0)]],
                                  constant MeshFrame& f [[buffer(0)]]) {
    constexpr sampler filtered(coord::normalized, address::clamp_to_edge, filter::linear);
    float2 px = floor(v.uv * f.viewport.zw);
    float random = fract(52.9829189f * fract(dot(px, float2(0.06711056f, 0.00583715f))));
    float3 rgb = float3(scene.sample(filtered, v.uv).rgb) + (random - 0.5f) / 255.0f;
    return half4(half3(clamp(rgb,0.0f,1.0f)),1.0h);
}
