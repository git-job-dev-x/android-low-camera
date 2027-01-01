# Android low resolution camera

Low resolution camera app for recording very long video clips.

Video clips are stored every 5 minutes. Video clips are stored in app directory.

Example usage: security camera.



## Install on Windows


---

**Android SDK install**

Install Java Development Kit (JDK).
The Android SDK requires Java to run. Download and install a compatible JDK.

Download x64 installer:
https://www.oracle.com/java/technologies/downloads/#jdk27-windows

Install JDK.

Ensure the `JAVA_HOME` environment variable is set to your JDK installation folder and the bin directory is added to your system Path,

Download commandlinetools-win_latest.zip:
https://developer.android.com/studio#command-line-tools-only

Create Android\sdk directory at C: (C:\Android\sdk)

Extract commandlinetools-win_latest.zip to C:\Android\sdk

Configure Environment Variables You need to tell Windows where the SDK tools are located so you can run them from any terminal.

Open the Start menu, search for "Edit the system environment variables," and open it.

Click Environment Variables.

Under User variables, click New and add `ANDROID_HOME` with the value C:\Android\sdk

Find the Path variable in User variables, select it, and click Edit.

Add the following paths to your system's Path environment variable:

`C:\Android\sdk\cmdline-tools\latest\bin`

`C:\Android\sdk\platform-tools`

`C:\Android\sdk\build-tools\<version>` (use version number in build-tools directory)

---

**Gradle install**

Download and install Gradle on Windows:
https://docs.gradle.org/current/userguide/installation.html#ex-installing-manually

Add the following path to your system's Path environment variable:

`C:\Gradle\gradle-<version>\bin` (use Gradle version number)

---

**Clone this repository**

`git clone https://github.com/git-job-dev-x/android-low-camera.git`

---

**Debug build**

`gradle assembleDebug`

Install to Android device:

`adb install app/build/outputs/apk/debug/app-debug.apk`

---

**Production build**

`gradle assemble`

Install to Android device:

`adb install app/build/outputs/apk/debug/app-release-unsigned.apk`
