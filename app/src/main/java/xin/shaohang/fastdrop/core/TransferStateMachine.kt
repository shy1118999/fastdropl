package xin.shaohang.fastdrop.core

enum class TransferRole { SEND, RECEIVE }

enum class TransferPhase {
    IDLE,
    PERMISSIONS,
    PICKING_FILES,
    PREPARING_LINK,
    WAITING_PEER,
    SCANNING,
    CONNECTING,
    HANDSHAKING,
    TRANSFERRING,
    SUCCESS,
    FAILED,
    CANCELLED,
}

enum class TransferEvent {
    START_SEND,
    START_RECEIVE,
    PERMISSIONS_GRANTED,
    PERMISSIONS_DENIED,
    FILES_PICKED,
    FILES_PICK_CANCELLED,
    LINK_READY,
    LINK_FAILED,
    QR_SCANNED,
    QR_INVALID,
    WIFI_CONNECTED,
    WIFI_FAILED,
    HANDSHAKE_OK,
    HANDSHAKE_FAILED,
    TRANSFER_DONE,
    TRANSFER_FAILED,
    CANCEL,
    RESET,
}

data class TransferMachineState(
    val phase: TransferPhase = TransferPhase.IDLE,
    val role: TransferRole? = null,
    val error: String? = null,
)

class TransferStateMachine(
    initial: TransferMachineState = TransferMachineState(),
) {
    var state: TransferMachineState = initial
        private set

    fun dispatch(event: TransferEvent, error: String? = null): TransferMachineState {
        state = reduce(state, event, error)
        return state
    }

    companion object {
        fun reduce(
            current: TransferMachineState,
            event: TransferEvent,
            error: String? = null,
        ): TransferMachineState {
            if (event == TransferEvent.RESET) {
                return TransferMachineState()
            }
            if (event == TransferEvent.CANCEL && current.phase !in TERMINAL && current.phase != TransferPhase.IDLE) {
                return current.copy(phase = TransferPhase.CANCELLED, error = error ?: "已取消")
            }

            return when (current.phase) {
                TransferPhase.IDLE -> when (event) {
                    TransferEvent.START_SEND -> TransferMachineState(TransferPhase.PERMISSIONS, TransferRole.SEND)
                    TransferEvent.START_RECEIVE -> TransferMachineState(TransferPhase.PERMISSIONS, TransferRole.RECEIVE)
                    else -> current
                }
                TransferPhase.PERMISSIONS -> when (event) {
                    TransferEvent.PERMISSIONS_GRANTED -> {
                        if (current.role == TransferRole.SEND) {
                            current.copy(phase = TransferPhase.PICKING_FILES, error = null)
                        } else {
                            current.copy(phase = TransferPhase.SCANNING, error = null)
                        }
                    }
                    TransferEvent.PERMISSIONS_DENIED -> current.copy(
                        phase = TransferPhase.PERMISSIONS,
                        error = error ?: "未授予必要权限",
                    )
                    else -> current
                }
                TransferPhase.PICKING_FILES -> when (event) {
                    TransferEvent.FILES_PICKED -> current.copy(phase = TransferPhase.PREPARING_LINK, error = null)
                    TransferEvent.FILES_PICK_CANCELLED -> TransferMachineState()
                    else -> current
                }
                TransferPhase.PREPARING_LINK -> when (event) {
                    TransferEvent.LINK_READY -> current.copy(phase = TransferPhase.WAITING_PEER, error = null)
                    TransferEvent.LINK_FAILED -> current.copy(phase = TransferPhase.FAILED, error = error ?: "无法创建直连通道")
                    else -> current
                }
                TransferPhase.WAITING_PEER -> when (event) {
                    TransferEvent.WIFI_CONNECTED -> current.copy(
                        phase = TransferPhase.HANDSHAKING,
                        error = null,
                    )
                    TransferEvent.HANDSHAKE_FAILED -> current.copy(
                        phase = TransferPhase.FAILED,
                        error = error ?: "会话校验失败",
                    )
                    else -> current
                }
                TransferPhase.SCANNING -> when (event) {
                    TransferEvent.QR_SCANNED -> current.copy(phase = TransferPhase.CONNECTING, error = null)
                    TransferEvent.QR_INVALID -> current.copy(error = error ?: "无法识别该二维码")
                    else -> current
                }
                TransferPhase.CONNECTING -> when (event) {
                    TransferEvent.WIFI_CONNECTED -> current.copy(phase = TransferPhase.HANDSHAKING, error = null)
                    TransferEvent.WIFI_FAILED -> current.copy(phase = TransferPhase.FAILED, error = error ?: "无法加入对方直连网络")
                    else -> current
                }
                TransferPhase.HANDSHAKING -> when (event) {
                    TransferEvent.HANDSHAKE_OK -> current.copy(phase = TransferPhase.TRANSFERRING, error = null)
                    TransferEvent.HANDSHAKE_FAILED -> current.copy(
                        phase = TransferPhase.FAILED,
                        error = error ?: "会话校验失败",
                    )
                    else -> current
                }
                TransferPhase.TRANSFERRING -> when (event) {
                    TransferEvent.TRANSFER_DONE -> current.copy(phase = TransferPhase.SUCCESS, error = null)
                    TransferEvent.TRANSFER_FAILED -> current.copy(
                        phase = TransferPhase.FAILED,
                        error = error ?: "传输失败",
                    )
                    else -> current
                }
                TransferPhase.SUCCESS, TransferPhase.FAILED, TransferPhase.CANCELLED -> current
            }
        }

        private val TERMINAL = setOf(
            TransferPhase.SUCCESS,
            TransferPhase.FAILED,
            TransferPhase.CANCELLED,
        )
    }
}
