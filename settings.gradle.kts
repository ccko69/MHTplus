pluginManagement {
  repositories {
    // google()
   // mavenCentral()
    maven { url = uri("https://maven.aliyun.com/repository/google") } // Aliyun Google mirror
    maven { url = uri("https://maven.aliyun.com/repository/public") } // Aliyun Maven Central mirror
    maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
  }
}
dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
  repositories {
    //google()
   // mavenCentral()
    maven { url = uri("https://maven.aliyun.com/repository/google") } // Aliyun Google mirror
    maven { url = uri("https://maven.aliyun.com/repository/public") } // Aliyun Maven Central mirror
    maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
  }
}

rootProject.name = "MHT+"
include(":app")
