<template>
  <router-view />
</template>
<style>
:root {
  --line:#e1e9ee; --ink:#152f43; --muted:#566d7f;
  --el-color-primary:#087e78; --el-color-primary-light-3:#279c90;
  --el-color-primary-light-5:#60b5ac; --el-color-primary-light-7:#a2d9d1;
  --el-color-primary-light-8:#c9ebe4; --el-color-primary-light-9:#e9f7f4;
  --el-color-primary-dark-2:#06605e; --el-border-radius-base:8px;
  --el-text-color-primary:var(--ink); --el-font-family:"Microsoft YaHei UI","PingFang SC",system-ui,sans-serif;
}
*,*::before,*::after { box-sizing:border-box }
body { margin:0; font-family:var(--el-font-family); color:var(--ink); background:#f5f8fa }
a { color:var(--el-color-primary); text-decoration:none }
a:hover { text-decoration:underline }
button,input,textarea,select { font:inherit }
button { cursor:pointer }
button:disabled { cursor:not-allowed }
:focus-visible { outline:3px solid #199588; outline-offset:3px }
.el-dialog,.el-message-box { max-width:calc(100vw - 32px) }
.el-alert__title { overflow-wrap:anywhere }
</style>
