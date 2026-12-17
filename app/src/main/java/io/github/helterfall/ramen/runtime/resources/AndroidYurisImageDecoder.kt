package io.github.helterfall.ramen.runtime.resources

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.helterfall.ramen.inspection.ImageEncoding
import io.github.helterfall.ramen.inspection.YurisDecodedAsset
import java.io.IOException

/** Converts YU-RIS decoded resources to Android bitmaps; OGG resources remain audio payloads. */
class AndroidYurisImageDecoder {
    @Throws(IOException::class)
    fun decode(asset: YurisDecodedAsset.Image): Bitmap {
        return when (asset.encoding) {
            ImageEncoding.YCG -> {
                val image = asset.ycgPixels
                    ?: throw IOException("The YCG asset does not contain decoded pixels.")
                val bitmap = try {
                    Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
                } catch (failure: RuntimeException) {
                    throw IOException("Could not allocate the decoded YCG bitmap.", failure)
                }
                try {
                    bitmap.setPixels(image.toArgbPixels(), 0, image.width, 0, 0, image.width, image.height)
                } catch (failure: RuntimeException) {
                    bitmap.recycle()
                    throw IOException("Could not copy decoded YCG pixels into the Android bitmap.", failure)
                }
                bitmap
            }
            ImageEncoding.PNG, ImageEncoding.BMP -> {
                val bytes = asset.encodedBytes
                    ?: throw IOException("The encoded image asset has no source bytes.")
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: throw IOException("Android BitmapFactory could not decode the YU-RIS image.")
            }
        }
    }
}
