package com.yamstack.viim.ui.design

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.yamstack.viim.R
import com.yamstack.viim.core.VehicleType

@get:StringRes val VehicleType.titleResource: Int
    get() = when (this) { VehicleType.MOTO -> R.string.vehicle_type_moto; VehicleType.VOITURE -> R.string.vehicle_type_car; VehicleType.VELO -> R.string.vehicle_type_bicycle }
val VehicleType.tint: Color
    get() = when (this) { VehicleType.MOTO -> ViimColors.blue; VehicleType.VOITURE -> ViimColors.navy; VehicleType.VELO -> ViimColors.green }
val VehicleType.icon: ImageVector
    get() = when (this) { VehicleType.MOTO -> Icons.Default.TwoWheeler; VehicleType.VOITURE -> Icons.Default.DirectionsCar; VehicleType.VELO -> Icons.Default.DirectionsBike }
