"""Research only. Integer windows in unrotated physical pre-correction coordinates.
No Android request, DNG writer, image upscaler or device whitelist.
SPDX-License-Identifier: GPL-3.0-or-later
"""
from dataclasses import dataclass


@dataclass(frozen=True)
class Window:
    l: int
    t: int
    r: int
    b: int

    @property
    def w(self): return self.r - self.l

    @property
    def h(self): return self.b - self.t

    def valid(self):
        return all(type(n) is int and 0 <= n <= 65535 for n in (self.l,self.t,self.r,self.b)) and self.w > 0 and self.h > 0

    def covers(self, other):
        return self.valid() and other.valid() and self.l <= other.l and self.t <= other.t and self.r >= other.r and self.b >= other.b


@dataclass(frozen=True)
class Frame:
    sensor: str                 # Ephemeral verified physical identity, not a published device ID.
    number: int
    timestamp_ns: int


@dataclass(frozen=True)
class Receipt:
    result: Frame
    image_timestamp_ns: int     # Image does not expose a Camera2 frame number.
    parent_frame_number: int
    target_sensor: str          # Obtained from actual pinned output/physical result, not requested zoom.
    raw_sensor_16: bool
    cropped_use_case: bool      # Requested on the RAW output and publicly advertised.
    pixel_mode_default: bool    # Maximum-resolution stream deliberately out of scope.
    pre: Window                 # Canonical pre-correction coordinate domain; can be zero-based.
    read: Window | None         # Same-result SCALER_RAW_CROP_REGION normalized into 'pre', not zoomRatio.
    buffer: Window              # Actual RAW payload (includes any optical black margins).
    calibrated_active: Window   # VERIFIED pixel-grid subset representing 'read'; not every Image.cropRect is this.
    calibrated_axis_aligned: bool  # Reject a distortion/uncalibrated crop-space transform.


def map_visible(receipt: Receipt, desired: Window) -> Window:
    """An enclosing ROI in the ORIGINAL, unrotated demosaiced sample grid, not an instruction to cut Bayer bytes.
    Fail closed for uncovered pixels, unknown geometry, stale metadata or a different physical lens.
    """
    q=receipt
    if not q.cropped_use_case or not q.raw_sensor_16 or not q.pixel_mode_default:
        raise ValueError("unsupported readout")
    if (not q.target_sensor or q.result.sensor != q.target_sensor or q.result.number < 0
            or q.result.number != q.parent_frame_number or q.result.timestamp_ns <= 0
            or q.result.timestamp_ns != q.image_timestamp_ns):
        raise ValueError("unbound frame")
    if not q.calibrated_axis_aligned:
        raise ValueError("unverified coordinate transform")
    if q.read is None or not q.pre.covers(q.read) or not q.pre.covers(desired):
        raise ValueError("unproven sensor region")
    if not q.read.covers(desired):
        raise ValueError("required field not captured")  # Never synthesize the missing FOV.
    a=q.calibrated_active
    if q.buffer.l or q.buffer.t or not q.buffer.covers(a):
        raise ValueError("unproven active samples")
    # Map both EXCLUSIVE edges, rounding outward (<1 source sample per edge).
    # Formula remains valid for offset windows and different horizontal/vertical ratios.
    x0=(desired.l-q.read.l)*a.w//q.read.w
    y0=(desired.t-q.read.t)*a.h//q.read.h
    x1=((desired.r-q.read.l)*a.w+q.read.w-1)//q.read.w
    y1=((desired.b-q.read.t)*a.h+q.read.h-1)//q.read.h
    return Window(a.l+x0,a.t+y0,a.l+x1,a.t+y1)


def from_local_pre(local: Window, pre: Window) -> Window:
    """Explicit adapter ONLY if supplied field is known to use (0,0) at pre's top-left.
    When working entirely in pre-local coordinates use pre=(0,0,width,height) and no shift.
    Never guess from similar dimensions, and never use a distortion-corrected preview rectangle here.
    """
    if not pre.valid() or not Window(0,0,pre.w,pre.h).covers(local):
        raise ValueError("unproven local coordinates")
    return Window(pre.l+local.l,pre.t+local.t,pre.l+local.r,pre.t+local.b)
