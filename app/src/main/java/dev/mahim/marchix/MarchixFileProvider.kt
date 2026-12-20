package dev.mahim.marchix

import androidx.core.content.FileProvider

/**
 * Dedicated provider for files opened or shared by MArchix.
 * Paths are configured in res/xml/file_paths.xml.
 */
class MarchixFileProvider : FileProvider()
