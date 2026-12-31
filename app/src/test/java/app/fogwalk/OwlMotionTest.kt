package app.fogwalk

import app.fogwalk.geo.Grid
import app.fogwalk.ui.map.OwlMotion
import org.junit.Assert.*
import org.junit.Test

class OwlMotionTest {
    @Test fun eightDirectionsMirrorThree() {
        val rows = listOf(0,1,2,3,4,3,2,1)
        for (i in 0..7) {
            val p = OwlMotion.direction(i * 45f, 2)
            assertEquals(rows[i], p.row); assertEquals(i > 4, p.mirror); assertEquals(2, p.frame)
        }
        assertEquals(0, OwlMotion.direction(359f, 0).row)
        assertEquals(1, OwlMotion.direction(22.5f, 0).row)
        assertTrue(OwlMotion.direction(-90f, 0).mirror)
    }
    @Test fun firstFixDoesNotAnimateFromOrigin() {
        val m = OwlMotion()
        val f = m.frame(52.0,45.0,1000,0f)
        assertEquals(52.0,f.lat,0.0); assertEquals(45.0,f.lon,0.0)
        assertFalse(f.moving); assertEquals(0,f.pose.frame)
    }
    @Test fun evenLongWifiJumpArrivesInThreeSecondsAndStops() {
        val m = OwlMotion()
        m.frame(0.0,0.0,1000,0f)
        val start = m.frame(0.0,150.0,2000,0f)
        assertEquals(0.0,start.lon,0.0); assertTrue(start.moving); assertEquals(2,start.pose.row)
        val halfway = m.frame(0.0,150.0,3500,0f)
        assertEquals(75.0,halfway.lon,1e-8)
        val end = m.frame(0.0,150.0,5000,0f)
        assertEquals(150.0,end.lon,0.0); assertFalse(end.moving)
        assertEquals(OwlMotion.Pose(2,0,false),end.pose)
    }
    @Test fun retargetMidFlightWithoutTeleporting() {
        val m = OwlMotion()
        m.frame(0.0,0.0,0,0f)
        m.frame(0.0,90.0,500,0f)
        val current=m.frame(0.0,90.0,2000,0f)
        val redirected=m.frame(0.0,-50.0,2000,0f)
        assertEquals(current.lon,redirected.lon,0.0)
        assertEquals(2,redirected.pose.row); assertTrue(redirected.pose.mirror)
        assertEquals(-50.0,m.frame(0.0,-50.0,5000,0f).lon,0.0)
    }
    @Test fun identicalFixesNeverRestartAnimation() {
        val m=OwlMotion()
        m.frame(0.0,0.0,0,0f)
        m.frame(0.0,10.0,100,0f)
        for (t in 200L..3200L step 100) m.frame(0.0,10.0,t,0f)
        val f=m.frame(0.0,10.0,3200,0f)
        assertEquals(10.0,f.lon,0.0); assertFalse(f.moving)
    }
    @Test fun framesSwapAndMapRotationChangesDirection() {
        val m=OwlMotion()
        m.frame(0.0,0.0,1000,0f)
        assertEquals(1,m.frame(0.0,90.0,2000,0f).pose.frame)
        assertEquals(2,m.frame(0.0,90.0,2230,0f).pose.frame)
        val f=m.frame(0.0,90.0,2460,90f)
        assertEquals(1,f.pose.frame); assertEquals(4,f.pose.row)
    }
    @Test fun shortMovementDoesNotLagThreeSeconds() {
        val m=OwlMotion()
        m.frame(0.0,0.0,1000,0f)
        val next=Grid.offset(0.0,0.0,1.0,90.0)
        m.frame(next.first,next.second,2000,0f)
        assertFalse(m.frame(next.first,next.second,2501,0f).moving)
    }
    @Test fun crossesDateLineTheShortWay() {
        val m=OwlMotion()
        m.frame(0.0,179.0,0,0f)
        m.frame(0.0,-179.0,1000,0f)
        val middle=m.frame(0.0,-179.0,2500,0f)
        assertEquals(180.0,kotlin.math.abs(middle.lon),1e-8)
        assertEquals(2,middle.pose.row); assertFalse(middle.pose.mirror)
        assertEquals(-179.0,m.frame(0.0,-179.0,4000,0f).lon,0.0)
    }
    @Test fun badCoordinatesDoNotChangeTargetAndResetStartsIdle() {
        val m=OwlMotion()
        m.frame(0.0,0.0,1000,0f)
        m.frame(0.0,90.0,2000,0f)
        assertEquals(90.0,m.frame(Double.NaN,100.0,5000,0f).lon,0.0)
        m.reset()
        assertFalse(m.frame(45.0,50.0,6000,0f).moving)
    }
}
