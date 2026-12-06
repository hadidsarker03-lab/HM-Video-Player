# ভিডিও প্লেয়ার – সেটআপ

## app/build.gradle (dependencies)

```gradle
dependencies {
    implementation "androidx.core:core-ktx:1.13.1"
    implementation "androidx.appcompat:appcompat:1.7.0"
    implementation "androidx.activity:activity-ktx:1.9.0"
    implementation "com.google.android.material:material:1.12.0"
    implementation "androidx.recyclerview:recyclerview:1.3.2"
    implementation "androidx.media3:media3-exoplayer:1.3.1"
    implementation "androidx.media3:media3-ui:1.3.1"
    implementation "com.github.bumptech.glide:glide:4.16.0"
}
```

`compileSdk 34`, `minSdk 24` বা তার বেশি রাখুন।

## মূল কোডে যেসব ভুল ছিল

1. **AndroidManifest-এ পারমিশন নেই** – `READ_MEDIA_VIDEO`, `READ_EXTERNAL_STORAGE` ও `INTERNET` লাগবে।
2. **অ্যাপে ফিরে এলে কালো স্ক্রিন** – `onStop`-এ প্লেয়ার release হতো, কিন্তু `onStart`-এ আবার তৈরি হতো না। এখন `onStart`-এ তৈরি ও `onStop`-এ release হয়, আগের পজিশনসহ।
3. **সোয়াইপ জেসচার কাজ করত না** – `PlayerView` টাচ ইভেন্ট নিজেই নিয়ে নিত। এখন `PlayerView`-এ `GestureDetector` বসানো হয়েছে।
4. **শুধু প্রথম ভিডিও চলত** – এখন সব ভিডিওর লিস্ট (থাম্বনেইলসহ) দেখায়।
5. **মেইন থ্রেডে ডাটাবেস কুয়েরি** – এখন ব্যাকগ্রাউন্ড থ্রেডে চলে।
6. **ডেপ্রিকেটেড `onRequestPermissionsResult`** – `ActivityResultContracts.RequestPermission` ব্যবহার করা হয়েছে।
7. **স্ক্রিন ঘোরালে প্লেয়ার রিসেট** – `configChanges` যোগ করা হয়েছে।
8. **ভিডিওর শেষের পরে seek** – `coerceIn(0, duration)` দিয়ে সীমা ঠিক করা হয়েছে।

## নতুন ফিচার

- ডাবল ট্যাপ: বামে ১০s পিছনে, ডানে ১০s সামনে
- অনুভূমিক সোয়াইপ: সিক
- বাম পাশে উপর-নিচ সোয়াইপ: ব্রাইটনেস
- ডান পাশে উপর-নিচ সোয়াইপ: ভলিউম
- ফুলস্ক্রিন (immersive) প্লেয়ার, ডার্ক থিম

## VLC ইঞ্জিন (ফলব্যাক)

- `libvlc-all:3.6.0` যোগ করা হয়েছে। `VlcPlayer.kt` libVLC-কে media3 `Player` হিসেবে মুড়ে দেয়, তাই PlayerActivity-র সব ফিচার (জেসচার, কিউ, ট্র্যাক, নোটিফিকেশন, ব্যাকগ্রাউন্ড) দুই ইঞ্জিনেই একই কাজ করে।
- ExoPlayer কনটেইনার/কোডেক এরর দিলে `PlaybackService` চুপচাপ VLC-তে বদলে যায় (প্লেলিস্ট, জায়গা, স্পিড, ভলিউম সাথে যায়)। More প্যানেলের "VLC ইঞ্জিনে চালান" দিয়ে হাতেও বদলানো যায়।
- নতুন তালিকা খুললে আবার ExoPlayer দিয়ে শুরু হয় (`PlaybackService.useExo()`)।
- EQ/বাস/ভার্চুয়ালাইজার VLC-র অডিও সেশনে লাগে (`--audiotrack-session-id`)। রিভার্ব শুধু ExoPlayer-এ।
- ভল্টের এনক্রিপ্টেড ফাইল VLC-তে চলে না (শুধু ExoPlayer-এর VaultDataSource পড়তে পারে)।
- APK ছোট রাখতে শুধু `arm64-v8a` ও `armeabi-v7a` রাখা হয়েছে।
