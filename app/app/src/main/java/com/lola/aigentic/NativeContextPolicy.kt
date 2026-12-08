package com.lola.aigentic

/** DETAIL only: known training context and small model. Physical RAM remains unverified. */
object NativeContextPolicy {
    fun choose(profile:CompactPrompt.Profile,trained:Long?,bytes:Long):Int {
        val requested=if(profile==CompactPrompt.Profile.DETAIL&&bytes in 1L..1073741824L&&trained!=null&&trained>=4096)4096 else 2048
        return if(trained!=null&&trained>=512)minOf(requested.toLong(),trained).toInt() else requested
    }
}
