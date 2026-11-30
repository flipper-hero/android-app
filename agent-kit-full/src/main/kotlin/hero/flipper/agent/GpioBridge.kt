package hero.flipper.agent

import com.flipperdevices.protobuf.Main
import com.flipperdevices.protobuf.gpio.GpioInputPull
import com.flipperdevices.protobuf.gpio.GpioPin
import com.flipperdevices.protobuf.gpio.GpioPinMode
import com.flipperdevices.protobuf.gpio.ReadPin
import com.flipperdevices.protobuf.gpio.SetInputPull
import com.flipperdevices.protobuf.gpio.SetPinMode
import com.flipperdevices.protobuf.gpio.WritePin
import hero.flipper.kit.FlipperError
import hero.flipper.kit.FlipperRpcClient

enum class FlipperGpioPin {
    Pc0, Pc1, Pc3, Pb2, Pb3, Pa4, Pa6, Pa7;

    val wire: String get() = name.lowercase()

    fun toProto(): GpioPin = when (this) {
        Pc0 -> GpioPin.PC0
        Pc1 -> GpioPin.PC1
        Pc3 -> GpioPin.PC3
        Pb2 -> GpioPin.PB2
        Pb3 -> GpioPin.PB3
        Pa4 -> GpioPin.PA4
        Pa6 -> GpioPin.PA6
        Pa7 -> GpioPin.PA7
    }

    companion object {
        fun parse(raw: String): FlipperGpioPin? = entries.firstOrNull { it.wire == raw.lowercase() }
    }
}

/** GPIO expansion header RPC calls. Absent from Play builds. */
class GpioBridge(private val rpc: FlipperRpcClient) {
    suspend fun setMode(pin: String, output: Boolean, pullUp: Boolean?) {
        val proto = pinOf(pin).toProto()
        if (output) {
            rpc.call(Main(gpio_set_pin_mode = SetPinMode(pin = proto, mode = GpioPinMode.OUTPUT)))
        } else {
            rpc.call(Main(gpio_set_pin_mode = SetPinMode(pin = proto, mode = GpioPinMode.INPUT)))
            val pull = when (pullUp) {
                true -> GpioInputPull.UP
                false -> GpioInputPull.DOWN
                null -> GpioInputPull.NO
            }
            rpc.call(Main(gpio_set_input_pull = SetInputPull(pin = proto, pull_mode = pull)))
        }
    }

    suspend fun read(pin: String): Boolean {
        val parts = rpc.call(Main(gpio_read_pin = ReadPin(pin = pinOf(pin).toProto())))
        val response = parts.firstOrNull()?.gpio_read_pin_response ?: throw FlipperError.UnexpectedResponse()
        return response.value_ != 0
    }

    suspend fun write(pin: String, level: Boolean) {
        rpc.call(Main(gpio_write_pin = WritePin(pin = pinOf(pin).toProto(), value_ = if (level) 1 else 0)))
    }

    private fun pinOf(pin: String): FlipperGpioPin =
        FlipperGpioPin.parse(pin) ?: throw FlipperError.InvalidPath(pin)
}
