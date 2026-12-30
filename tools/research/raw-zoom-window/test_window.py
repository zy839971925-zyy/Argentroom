# SPDX-License-Identifier: GPL-3.0-or-later
from dataclasses import replace
from fractions import Fraction
import unittest
from window import Frame,Receipt,Window as W,map_visible,from_local_pre


Q=Receipt(Frame("physicalA",31,8005),8005,31,"physicalA",True,True,True,
          W(64,24,8064,6024),W(2064,1524,6064,4524),W(0,0,4032,3016),W(16,8,4016,3008),True)
WANT=W(2064,1524,6064,4524)


class SensorWindow(unittest.TestCase):
    def test_same_two_times_fov_is_not_cropped_twice(self):
        self.assertEqual(map_visible(Q,WANT),Q.calibrated_active)
        # A full 48MP frame saved first and then cropped to this field also has 12MP.
        # A binned 12MP full frame cropped to this field instead retains 3MP, not 12MP.
        self.assertEqual(WANT.w*WANT.h,12_000_000)
        self.assertEqual((WANT.w//2)*(WANT.h//2),3_000_000)

    def test_partial_sensor_zoom_needs_only_the_residual_offset_window(self):
        # Camera captured a wider/mildly off-centre region, not our requested 2x field.
        q=replace(Q,read=W(1564,1024,6564,4774))
        self.assertEqual(map_visible(q,WANT),W(416,408,3616,2808))
        self.assertNotEqual(408,8+(3000-2400)//2)  # Centered guess loses 100 actual rows.

    def test_explicit_pre_local_conversion_and_nonzero_buffer_margin(self):
        self.assertEqual(from_local_pre(W(2000,1500,6000,4500),Q.pre),WANT)
        self.assertEqual(map_visible(Q,from_local_pre(W(2000,1500,6000,4500),Q.pre)),Q.calibrated_active)
        with self.assertRaises(ValueError): from_local_pre(W(0,0,8001,6000),Q.pre)

    def test_unrecoverable_outside_field(self):
        with self.assertRaisesRegex(ValueError,"not captured"):
            map_visible(replace(Q,read=W(2300,1524,6300,4524)),WANT)

    def test_odd_rounding_encloses_target_by_less_than_one_source_pixel(self):
        q=replace(Q,pre=W(1,1,30,30),read=W(3,4,16,15),buffer=W(0,0,12,13),calibrated_active=W(2,3,9,11))
        for l in range(3,16):
          for t in range(4,15):
            for r in range(l+1,17):
              for b in range(t+1,16):
                want=W(l,t,r,b); mapped=map_visible(q,want); self.assertTrue(q.calibrated_active.covers(mapped))
                for pos,edge,base,origin,span,pixels,left in ((l,mapped.l,2,3,13,7,True),(t,mapped.t,3,4,11,8,True),(r,mapped.r,2,3,13,7,False),(b,mapped.b,3,4,11,8,False)):
                    exact=base+Fraction((pos-origin)*pixels,span)
                    excess=exact-edge if left else edge-exact
                    self.assertTrue(0 <= excess < 1)

    def test_non_camera_or_unverified_evidence_rejected(self):
        for patch in [dict(cropped_use_case=False),dict(raw_sensor_16=False),dict(pixel_mode_default=False),
            dict(target_sensor="other"),dict(parent_frame_number=32),dict(image_timestamp_ns=8004),
            dict(read=None),dict(read=W(0,0,8010,6024)),dict(calibrated_active=W(0,0,5000,5000)),
            dict(calibrated_axis_aligned=False)]:
            with self.subTest(patch=patch),self.assertRaises(ValueError):
                map_visible(replace(Q,**patch),WANT)

    def test_pixel_oracle_for_offset_readout_and_orientation(self):
        # Generate physical positions independently, with optical-black guards.
        # Unique synthetic pixel IDs let us prove position, not just width/height.
        scene=[[y*512+x for x in range(144)] for y in range(100)]
        q=replace(Q,pre=W(12,4,140,100),read=W(24,16,104,80),buffer=W(0,0,86,70),calibrated_active=W(2,4,82,68))
        raw=[[-1]*86 for _ in range(70)]
        for y in range(64):
            raw[4+y][2:82]=scene[16+y][24:104]
        desired=W(40,24,88,60);w=map_visible(q,desired)
        extract=[r[w.l:w.r] for r in raw[w.t:w.b]]
        oracle=[r[40:88] for r in scene[24:60]]
        self.assertEqual(extract,oracle)
        def rotated(grid,exif):
            for _ in range({1:0,6:1,3:2,8:3}[exif]): grid=list(map(list,zip(*grid[::-1])))
            return grid
        for exif in [1,6,3,8]:
            result=rotated(extract,exif)
            self.assertEqual(result,rotated(oracle,exif))
            sx,sy={1:(40,24),6:(40,59),3:(87,59),8:(87,24)}[exif]
            self.assertEqual(result[0][0],sy*512+sx)


if __name__=="__main__": unittest.main()
