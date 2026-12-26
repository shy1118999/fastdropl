package xin.shaohang.fastdrop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferStateMachineTest {
    @Test
    fun sendHappyPath() {
        val machine = TransferStateMachine()
        machine.dispatch(TransferEvent.START_SEND)
        assertEquals(TransferPhase.PERMISSIONS, machine.state.phase)
        assertEquals(TransferRole.SEND, machine.state.role)

        machine.dispatch(TransferEvent.PERMISSIONS_GRANTED)
        assertEquals(TransferPhase.PICKING_FILES, machine.state.phase)

        machine.dispatch(TransferEvent.FILES_PICKED)
        assertEquals(TransferPhase.PREPARING_LINK, machine.state.phase)

        machine.dispatch(TransferEvent.LINK_READY)
        assertEquals(TransferPhase.WAITING_PEER, machine.state.phase)

        machine.dispatch(TransferEvent.WIFI_CONNECTED)
        assertEquals(TransferPhase.HANDSHAKING, machine.state.phase)

        machine.dispatch(TransferEvent.HANDSHAKE_OK)
        assertEquals(TransferPhase.TRANSFERRING, machine.state.phase)

        machine.dispatch(TransferEvent.TRANSFER_DONE)
        assertEquals(TransferPhase.SUCCESS, machine.state.phase)
        assertNull(machine.state.error)
    }

    @Test
    fun receiveHappyPath() {
        val machine = TransferStateMachine()
        machine.dispatch(TransferEvent.START_RECEIVE)
        machine.dispatch(TransferEvent.PERMISSIONS_GRANTED)
        assertEquals(TransferPhase.SCANNING, machine.state.phase)

        machine.dispatch(TransferEvent.QR_INVALID, "bad")
        assertEquals(TransferPhase.SCANNING, machine.state.phase)
        assertEquals("bad", machine.state.error)

        machine.dispatch(TransferEvent.QR_SCANNED)
        assertEquals(TransferPhase.CONNECTING, machine.state.phase)

        machine.dispatch(TransferEvent.WIFI_CONNECTED)
        assertEquals(TransferPhase.HANDSHAKING, machine.state.phase)

        machine.dispatch(TransferEvent.HANDSHAKE_OK)
        machine.dispatch(TransferEvent.TRANSFER_DONE)
        assertEquals(TransferPhase.SUCCESS, machine.state.phase)
    }

    @Test
    fun cancelFromWaitingPeer() {
        val machine = TransferStateMachine()
        machine.dispatch(TransferEvent.START_SEND)
        machine.dispatch(TransferEvent.PERMISSIONS_GRANTED)
        machine.dispatch(TransferEvent.FILES_PICKED)
        machine.dispatch(TransferEvent.LINK_READY)
        machine.dispatch(TransferEvent.CANCEL)
        assertEquals(TransferPhase.CANCELLED, machine.state.phase)
    }

    @Test
    fun wifiFailureAndReset() {
        val machine = TransferStateMachine()
        machine.dispatch(TransferEvent.START_RECEIVE)
        machine.dispatch(TransferEvent.PERMISSIONS_GRANTED)
        machine.dispatch(TransferEvent.QR_SCANNED)
        machine.dispatch(TransferEvent.WIFI_FAILED, "timeout")
        assertEquals(TransferPhase.FAILED, machine.state.phase)
        assertEquals("timeout", machine.state.error)

        machine.dispatch(TransferEvent.RESET)
        assertEquals(TransferPhase.IDLE, machine.state.phase)
        assertNull(machine.state.role)
    }

    @Test
    fun permissionDeniedStaysOnPermissionsForRetry() {
        val machine = TransferStateMachine()
        machine.dispatch(TransferEvent.START_SEND)
        machine.dispatch(TransferEvent.PERMISSIONS_DENIED)
        assertEquals(TransferPhase.PERMISSIONS, machine.state.phase)
        machine.dispatch(TransferEvent.PERMISSIONS_GRANTED)
        assertEquals(TransferPhase.PICKING_FILES, machine.state.phase)
    }

    @Test
    fun illegalEventsAreIgnored() {
        val machine = TransferStateMachine()
        machine.dispatch(TransferEvent.TRANSFER_DONE)
        assertEquals(TransferPhase.IDLE, machine.state.phase)
        machine.dispatch(TransferEvent.START_SEND)
        machine.dispatch(TransferEvent.LINK_READY)
        assertEquals(TransferPhase.PERMISSIONS, machine.state.phase)
    }
}
