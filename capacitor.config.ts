import { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'com.fruitpro.test',
  appName: 'FruitPro测试版',
  webDir: 'dist',
  server: {
    androidScheme: 'https'
  }
};

export default config;
