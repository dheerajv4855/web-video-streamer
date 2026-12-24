package com.zapvideostreamer.tv.receiver

import android.content.Context
import com.google.android.gms.cast.tv.CastReceiverOptions
import com.google.android.gms.cast.tv.ReceiverOptionsProvider
import com.zapvideostreamer.tv.R

class CastConnectOptionsProvider : ReceiverOptionsProvider {
    override fun getOptions(context: Context): CastReceiverOptions =
        CastReceiverOptions.Builder(context)
            .setCastAppId(context.getString(R.string.cast_connect_app_id))
            .setStatusText(context.getString(R.string.app_name))
            .setVersionCode(1)
            .build()
}
