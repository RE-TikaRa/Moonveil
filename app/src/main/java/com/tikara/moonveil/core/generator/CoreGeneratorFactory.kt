package com.tikara.moonveil.core.generator

import com.tikara.moonveil.core.model.CoreType

class CoreGeneratorFactory {
    fun create(coreType: CoreType): TargetGenerator = when (coreType) {
        CoreType.Mihomo -> MihomoConfigGenerator()
        CoreType.Xray -> XrayConfigGenerator()
        CoreType.SingBox -> SingBoxConfigGenerator()
    }
}
