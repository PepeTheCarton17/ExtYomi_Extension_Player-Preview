import com.android.build.api.dsl.CommonExtension
import mihon.buildlogic.configureCompose

plugins {
    id("com.android.library")

    id("mihon.code.lint")
}

configureCompose(extensions.getByName("android") as CommonExtension)
