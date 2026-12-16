# Placeholder podspec for the iOS native core (not built on Linux).
# Build with: cmake -G Xcode ... -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_ARCHITECTURES=arm64
# and collect libshaman_core.a + ShamanCore.mm into an XCFramework for the app.
Pod::Spec.new do |s|
  s.name             = 'ShamanCore'
  s.version          = '0.1.0'
  s.summary          = 'shaman agent core for shaman-mobile'
  s.homepage         = 'https://github.com/nikolas-chambers/shaman-mobile'
  s.license          = { :type => 'MIT', :file => '../LICENSE' }
  s.author           = { 'Nikolas Chambers' => 'nikolas-chambers@users.noreply.github.com' }
  s.source           = { :git => 'https://github.com/nikolas-chambers/shaman-mobile.git', :tag => s.version.to_s }
  s.platform         = :ios, '15.0'
  s.source_files     = 'ShamanCore.mm'
  s.vendored_libraries = 'libshaman_core.a'
  s.libraries        = 'c++'
end
