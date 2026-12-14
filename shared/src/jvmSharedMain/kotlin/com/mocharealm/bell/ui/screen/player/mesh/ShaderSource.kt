// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

internal object ShaderSource {
    // Coordinates are normalized to the long edge. Each basis packs the rotation
    // and inverse size of one mirrored copy of the cover.
    const val SCENE =
        """
        uniform shader art;
        uniform float4 viewport;
        uniform float4 orbit;
        uniform float4 layers;
        uniform float3 tone;

        float2 rotate(float2 p, float2 basis) {
            return float2(dot(p, float2(basis.x, -basis.y)), dot(p, basis.yx));
        }

        half4 main(float2 xy) {
            float2 p = (xy * viewport.xy - 0.5) * viewport.zw;
            float2 uv = rotate(p - orbit.xy, orbit.zw);
            float scrim = tone.x + 0.0076;
            if (max(abs(uv.x), abs(uv.y)) > 0.5) {
                uv = rotate(p - float2(-0.25, 0.15), layers.zw);
                scrim = tone.x + 0.0152;
                if (max(abs(uv.x), abs(uv.y)) > 0.5) {
                    uv = rotate(p, layers.xy);
                    scrim = tone.x;
                }
            }
            float3 rgb = art.eval((0.5 - uv) * 128.0).rgb * (1.0 - scrim);
            rgb = (rgb - 0.5) * tone.z + 0.5;
            float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
            rgb = mix(float3(luma), rgb, tone.y);
            return half4(clamp(rgb * 0.905 + 0.095, 0.0, 1.0), 1.0);
        }
    """

    const val FINAL =
        """
        uniform shader scene;
        uniform float2 resolution;
        uniform float2 renderSize;
        half4 main(float2 uv) {
            // Texture texels span many output pixels. Dither at raster scale instead.
            float2 pixel = floor(uv * renderSize);
            float noise = fract(52.9829189 * fract(dot(pixel, float2(0.06711056, 0.00583715))));
            float3 rgb = scene.eval(uv * resolution).rgb;
            return half4(rgb + (noise - 0.5) / 255.0, 1.0);
        }
    """
}
