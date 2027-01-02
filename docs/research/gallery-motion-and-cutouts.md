# Gallery selection continuity / 图库选择动效与边缘滚动

The former selection geometry allocated the spring at its already-selected
destination when the first cell was long-pressed, then removed the geometry
animation when the last cell left selection mode. Both boundaries could
snap. The same per-cell float spring now drives inset and rounded outline in
both directions, with state read in layout/layer (not every composition).
Cells that enter the visible lazy viewport already selected start settled;
the outer input target remains fixed and typography is not scaled. Reduce
Motion selects the final geometry without travel.

Drag-select formerly ran a fixed 16 ms loop for the entire duration of a
drag, even when the pointer was not near an edge or the list had reached
that end. The new loop runs on the actual frame clock at the edge, with
bounded pixels-per-second independent of refresh rate, one scroll mutation,
and no loop in the center or at the end of the list. The original selection
anchor and current verified projection are preserved. Starting on a grid
gap no longer creates an invisible selection anchor; second-pointer gestures
cancel the range drag; the gesture's owner follows the viewport and layout
direction.

Separately, the wide editor's cutout-aware bar used to skip only the first
protected hole when placing each start-side button. Two close/overlapping
holes could still cover it. The start side now advances past **every**
overlapping interval (the end side already did this); right and bottom
insets are observed along with the left/top. The phone retains its existing
Silverphase top bar, not the historical compact pill layout.

Design/reference:
- Android Compose performance guidance: defer frequent state reads to the
  layout/draw phases where possible
  https://developer.android.com/develop/ui/compose/performance/bestpractices
- Android Compose UI gestures and cancellable pointer processing:
  https://developer.android.com/develop/ui/compose/touch-input/pointer-input/understand-gestures
- Material accessibility: touch targets remain stable while visual-frame
  geometry changes https://developer.android.com/develop/ui/compose/accessibility/api-defaults

No new dependency, actual photo data/cache change, animation over the
photographic image content, or hardware performance claim.
