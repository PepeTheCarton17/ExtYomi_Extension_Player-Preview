import com.android.build.api.dsl.ApplicationExtension
import mihon.buildlogic.AndroidConfig
import mihon.buildlogic.configureAndroid
import mihon.buildlogic.configureTest

plugins {
    id("com.android.application")

    id("mihon.code.lint")
}

val android = extensions.getByName("android") as ApplicationExtension
android.defaultConfig.apply {
    targetSdk = AndroidConfig.TARGET_SDK
}
configureAndroid(android)
configureTest()
