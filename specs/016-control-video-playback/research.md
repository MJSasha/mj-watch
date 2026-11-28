# Research — Player Refresh

## UI layers

**Decision** — Put one slide-in host above the existing full-screen player. Route episode, video settings, and track menus through it using existing actions and visibility state.

**Rationale** — Mobile and TV already share the timeline renderer. The TV episode dialog and activity settings dialog use different focus paths. A shared host lets touch and D-pad retain their behavior and keeps the timeline coordinates independent of panel width.

**Alternatives considered** — A split layout changes seek geometry. Independent windows duplicate animation and focus handling.

## Video blur

**Decision** — Keep Media3's existing SurfaceView. Reuse a safe snapshot from the existing bounded frame capture, or request one small PixelCopy sample when opening if necessary. Map it to the displayed video bounds and clip it to the panel. Apply RenderEffect to the image layer on API 31+ and show the dark scrim immediately, retaining it on API 26–30 and whenever capture or blur is unavailable. Invalidate pending results on close, media change, or PiP. Keep panel ownership of the displayed frame independent of buffers recycled by the sampler.

**Rationale** — The settings text and controls stay sharp. Capturing at panel open bounds the cost and handles unsupported or protected surfaces without interrupting playback. [PixelCopy](https://developer.android.com/reference/android/view/PixelCopy) and [RenderEffect](https://developer.android.com/reference/android/graphics/RenderEffect)

**Alternatives considered** — Continuous capture adds work during playback. Switching to TextureView changes part of the video pipeline. The ambient VideoBackdrop samples edge colors and cannot supply spatial blur.

## Episode identity and progress

**Decision** — Derive display metadata from existing episode metadata and the current parser. Keep routing by original queue index. Draw the approved track with existing position, duration and available buffer values. Use the project's green-to-cyan palette and a small white thumb with a soft halo.

**Rationale** — Grouping and labels stay independent from playback selection, and rendered progress remains tied to actual seek values.

**Alternatives considered** — Inferring numbering from visual order mislabels mixed seasons and partial queues. A separate player or data source adds a second playback state.
