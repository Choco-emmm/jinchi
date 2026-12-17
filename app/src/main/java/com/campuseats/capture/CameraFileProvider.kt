package com.campuseats.capture

import androidx.core.content.FileProvider

/** 相机与安装器使用不同的组件名，各自只开放对应的目录。 */
class CameraFileProvider : FileProvider()
