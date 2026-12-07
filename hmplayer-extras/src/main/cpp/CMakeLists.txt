cmake_minimum_required(VERSION 3.22)
project(hmdemux C)
set(FF ${CMAKE_SOURCE_DIR}/../../../ffmpeg-out/${ANDROID_ABI})
add_library(hmdemux SHARED hm_demux.c hm_video.c)
target_include_directories(hmdemux PRIVATE ${FF}/include)
target_link_directories(hmdemux PRIVATE ${FF}/lib)
target_link_libraries(hmdemux avformat avcodec avutil android log m z)

# FFmpeg-এর NEON asm ফাইল shared lib-এ লিংক করতে symbol গুলো লোকালি বাঁধতে হয়
target_link_options(hmdemux PRIVATE -Wl,-Bsymbolic -Wl,--exclude-libs,ALL)
