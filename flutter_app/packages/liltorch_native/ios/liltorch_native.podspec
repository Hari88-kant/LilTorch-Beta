Pod::Spec.new do |s|
  s.name = 'liltorch_native'
  s.version = '0.2.0'
  s.summary = 'LilTorch portable native inference, document intelligence, OCR, and OS pickers'
  s.homepage = 'https://github.com/Hari88-kant/LilTorch-Beta'
  s.license = { :type => 'MIT' }
  s.author = { 'LilTorch' => 'dev@liltorch.local' }
  s.source = { :path => '.' }
  s.source_files = 'Classes/**/*.{h,cpp,mm}'
  s.public_header_files = 'Classes/LilTorchNativePlugin.h'
  s.dependency 'Flutter'
  s.platform = :ios, '16.4'
  s.vendored_frameworks = 'Frameworks/llama.xcframework'
  s.frameworks = 'Foundation', 'UIKit', 'Metal', 'Accelerate', 'PDFKit', 'Vision', 'PhotosUI', 'UniformTypeIdentifiers', 'CoreGraphics'
  s.libraries = 'c++'
  s.pod_target_xcconfig = { 'DEFINES_MODULE' => 'YES', 'CLANG_CXX_LANGUAGE_STANDARD' => 'c++17' }
end
