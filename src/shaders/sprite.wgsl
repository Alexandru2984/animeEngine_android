// Sprite shader for animaEngine
// Renders textured quads with per-vertex color/opacity

struct Uniforms {
    projection: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> uniforms: Uniforms;

struct VertexInput {
    @location(0) position: vec2<f32>,
    @location(1) tex_coord: vec2<f32>,
    @location(2) color: vec4<f32>,
};

struct VertexOutput {
    @builtin(position) clip_position: vec4<f32>,
    @location(0) tex_coord: vec2<f32>,
    @location(1) color: vec4<f32>,
};

@vertex
fn vs_main(model: VertexInput) -> VertexOutput {
    var out: VertexOutput;
    out.clip_position = uniforms.projection * vec4<f32>(model.position, 0.0, 1.0);
    out.tex_coord = model.tex_coord;
    out.color = model.color;
    return out;
}

@group(1) @binding(0)
var t_diffuse: texture_2d<f32>;
@group(1) @binding(1)
var s_diffuse: sampler;

// Whether the surface encodes to sRGB itself, as an `...Srgb` format does
// (nearly always). Where it does not (OpenGL ES without EGL's sRGB
// colorspace, as on some Android devices) the shader encodes, or every
// colour comes out dark and dark gradients step to black.
override SURFACE_SRGB: bool = true;

fn encode_srgb(linear: vec3<f32>) -> vec3<f32> {
    let c = max(linear, vec3<f32>(0.0));
    let low = c * 12.92;
    let high = 1.055 * pow(c, vec3<f32>(1.0 / 2.4)) - 0.055;
    return select(high, low, c <= vec3<f32>(0.0031308));
}

@fragment
fn fs_main(in: VertexOutput) -> @location(0) vec4<f32> {
    let tex_color = textureSample(t_diffuse, s_diffuse, in.tex_coord);
    // Multiply texture by vertex color for tinting and opacity control
    let final_color = tex_color * in.color;
    var rgb = final_color.rgb;
    if (!SURFACE_SRGB) {
        rgb = encode_srgb(rgb);
    }
    // Premultiply alpha for correct compositing with transparent window
    return vec4<f32>(rgb * final_color.a, final_color.a);
}
