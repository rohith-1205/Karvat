package karvat.app.debug

import androidx.core.content.FileProvider

/**
 * Dedicated FileProvider subclass for debug dataset CSVs so it does not collide
 * with the main app FileProvider during manifest merging.
 */
class DatasetFileProvider : FileProvider()
