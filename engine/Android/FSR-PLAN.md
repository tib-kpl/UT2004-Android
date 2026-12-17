# FSR / upscaling branch (feature/fsr)

Goal: render the 3D game at a reduced size and upscale it with FSR 1 (EASU + RCAS) instead of Android's bilinear stretch.

## Today
- `GameActivity.applyRenderScale()` sets the SurfaceView to a fixed smaller size; Android's compositor stretches it.
  The engine believes the window is that small, so UI and mouse/touch mapping stay consistent.
- Frame path: `UGL4ESRenderDevice::Lock` (glViewport/glScissor to Viewport->SizeX/Y) -> render -> `Present` = `SDL_GL_SwapWindow`.

## Plan
1. Keep the engine's SizeX/SizeY = internal (low) size, so GUI, HUD and input mapping do not change.
2. Make the SurfaceView native size again when an upscaler is selected.
3. `Lock`: bind an offscreen FBO (colour texture at internal size, with depth/stencil as the default framebuffer has).
4. `Present`: bind the default framebuffer, viewport = drawable size (`SDL_GL_GetDrawableSize`), draw a full-screen triangle
   with the EASU shader (and RCAS for "sharp"), then `SDL_GL_SwapWindow`.
5. Setting: `UpscaleMode` (0 Android stretch, 1 FSR 1, 2 FSR 1 sharp) as a GL4ESRenderDevice ini key fed from the launcher pref,
   selector in Android settings > Display, next to the resolution.

## Risks to test on the consoles
- GL4ES must support the FBO + GLSL calls (`glBindFramebufferEXT`, `glCreateShader`, `glUseProgram` are declared in GL4ESFuncs.h).
- Anything the engine reads back (ReadPixels, screenshots, map shots) must read the FBO.
- Touch/mouse mapping when the window is native but SizeX is internal (the GUI cursor).
- The HUD is drawn in the same pass, so it is upscaled too (FSR's sharpening keeps it readable).

Status: first implementation works on Odin 2 Portal and AYN Thor (bicubic + sharpening modes). It is bicubic Catmull-Rom + unsharp, not AMD FSR itself. Untested: official-menu cursor mapping and screenshots with the upscaler on.
