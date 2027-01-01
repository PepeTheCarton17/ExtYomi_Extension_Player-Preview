import com.android.build.api.dsl.CommonExtension
import mihon.buildlogic.configureAndroid
import mihon.buildlogic.configureTest

plugins {
    id("com.android.library")

    id("mihon.code.lint")
}

val android = extensions.getByName("android") as CommonExtension
configureAndroid(android)
configureTest()
