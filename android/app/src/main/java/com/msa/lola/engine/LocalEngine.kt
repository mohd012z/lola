package com.msa.lola.engine
interface LocalEngine : AIProvider {
    suspend fun loadModel(path: String): ProviderHealth
    suspend fun unload()
}
