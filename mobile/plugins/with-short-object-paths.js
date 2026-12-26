const { withAppBuildGradle } = require('expo/config-plugins');

/**
 * Windows refuses paths of more than 260 characters, and the C++ build of React Native makes longer ones.
 * With this limit, CMake replaces the long folder names of the object files with a hash.
 */
module.exports = (config) => withAppBuildGradle(config, (gradle) => {
  gradle.modResults.contents += `
android.defaultConfig.externalNativeBuild.cmake.arguments "-DCMAKE_OBJECT_PATH_MAX=230"
`;
  return gradle;
});
