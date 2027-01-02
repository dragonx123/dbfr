/* Brain for Obsidian — talks to your brain server (brain.py serve, e.g. on your NAS).
   Plain JavaScript, no build step. Obsidian loads this file as-is. */
"use strict";
const { Plugin, ItemView, Modal, SuggestModal, PluginSettingTab, Setting, Notice: PlainNotice, requestUrl, MarkdownRenderer, TFile } = require("obsidian");

/* The plugin's own emojis are drawn as icons, the same ones as in the web app. What you or the AI wrote keeps its emoji.
   Icons: Phosphor duotone (phosphoricons.com), MIT License, Copyright (c) 2023 Phosphor Icons. emoji: [name, soft shape, line] */
const ART = {
  "🃏": ["cards-three", "M216,104v96a8,8,0,0,1-8,8H48a8,8,0,0,1-8-8V104a8,8,0,0,1,8-8H208A8,8,0,0,1,216,104Z", "M208,88H48a16,16,0,0,0-16,16v96a16,16,0,0,0,16,16H208a16,16,0,0,0,16-16V104A16,16,0,0,0,208,88Zm0,112H48V104H208v96ZM48,64a8,8,0,0,1,8-8H200a8,8,0,0,1,0,16H56A8,8,0,0,1,48,64ZM64,32a8,8,0,0,1,8-8H184a8,8,0,0,1,0,16H72A8,8,0,0,1,64,32Z"],
  "🏠": ["house-line", "M216,116.69V216H152V152H104v64H40V116.69l82.34-82.35a8,8,0,0,1,11.32,0Z", "M240,208H224V136l2.34,2.34A8,8,0,0,0,237.66,127L139.31,28.68a16,16,0,0,0-22.62,0L18.34,127a8,8,0,0,0,11.32,11.31L32,136v72H16a8,8,0,0,0,0,16H240a8,8,0,0,0,0-16ZM48,120l80-80,80,80v88H160V152a8,8,0,0,0-8-8H104a8,8,0,0,0-8,8v56H48Zm96,88H112V160h32Z"],
  "🔒": ["lock", "M216,96V208a8,8,0,0,1-8,8H48a8,8,0,0,1-8-8V96a8,8,0,0,1,8-8H208A8,8,0,0,1,216,96Z", "M208,80H176V56a48,48,0,0,0-96,0V80H48A16,16,0,0,0,32,96V208a16,16,0,0,0,16,16H208a16,16,0,0,0,16-16V96A16,16,0,0,0,208,80ZM96,56a32,32,0,0,1,64,0V80H96ZM208,208H48V96H208V208Zm-68-56a12,12,0,1,1-12-12A12,12,0,0,1,140,152Z"],
  "🌐": ["globe", "M224,128a96,96,0,1,1-96-96A96,96,0,0,1,224,128Z", "M128,24h0A104,104,0,1,0,232,128,104.12,104.12,0,0,0,128,24Zm88,104a87.61,87.61,0,0,1-3.33,24H174.16a157.44,157.44,0,0,0,0-48h38.51A87.61,87.61,0,0,1,216,128ZM102,168H154a115.11,115.11,0,0,1-26,45A115.27,115.27,0,0,1,102,168Zm-3.9-16a140.84,140.84,0,0,1,0-48h59.88a140.84,140.84,0,0,1,0,48ZM40,128a87.61,87.61,0,0,1,3.33-24H81.84a157.44,157.44,0,0,0,0,48H43.33A87.61,87.61,0,0,1,40,128ZM154,88H102a115.11,115.11,0,0,1,26-45A115.27,115.27,0,0,1,154,88Zm52.33,0H170.71a135.28,135.28,0,0,0-22.3-45.6A88.29,88.29,0,0,1,206.37,88ZM107.59,42.4A135.28,135.28,0,0,0,85.29,88H49.63A88.29,88.29,0,0,1,107.59,42.4ZM49.63,168H85.29a135.28,135.28,0,0,0,22.3,45.6A88.29,88.29,0,0,1,49.63,168Zm98.78,45.6a135.28,135.28,0,0,0,22.3-45.6h35.66A88.29,88.29,0,0,1,148.41,213.6Z"],
  "🔌": ["plugs-connected", "M185,127,127,185a24,24,0,0,1-33.94,0L71,162.91A24,24,0,0,1,71,129L129,71a24,24,0,0,1,33.94,0L185,93.09A24,24,0,0,1,185,127Z", "M237.66,18.34a8,8,0,0,0-11.32,0l-52.4,52.41-5.37-5.38a32.05,32.05,0,0,0-45.26,0L100,88.69l-6.34-6.35A8,8,0,0,0,82.34,93.66L88.69,100,65.37,123.31a32,32,0,0,0,0,45.26l5.38,5.37-52.41,52.4a8,8,0,0,0,11.32,11.32l52.4-52.41,5.37,5.38a32.06,32.06,0,0,0,45.26,0L156,167.31l6.34,6.35a8,8,0,0,0,11.32-11.32L167.31,156l23.32-23.31a32,32,0,0,0,0-45.26l-5.38-5.37,52.41-52.4A8,8,0,0,0,237.66,18.34Zm-116.29,161a16,16,0,0,1-22.62,0L76.69,157.25a16,16,0,0,1,0-22.62L100,111.31,144.69,156Zm57.94-57.94h0L156,144.69,111.31,100l23.32-23.31a16,16,0,0,1,22.62,0l22.06,22a16,16,0,0,1,0,22.63ZM88.57,35A8,8,0,0,1,103.43,29l8,20A8,8,0,0,1,96.57,55ZM24.57,93A8,8,0,0,1,35,88.57l20,8A8,8,0,0,1,49,111.43l-20-8A8,8,0,0,1,24.57,93ZM231.43,163a8,8,0,0,1-10.4,4.46l-20-8A8,8,0,1,1,207,144.57l20,8A8,8,0,0,1,231.43,163Zm-64,58.06A8,8,0,0,1,152.57,227l-8-20A8,8,0,0,1,159.43,201Z"],
  "✅": ["check-circle", "M224,128a96,96,0,1,1-96-96A96,96,0,0,1,224,128Z", "M173.66,98.34a8,8,0,0,1,0,11.32l-56,56a8,8,0,0,1-11.32,0l-24-24a8,8,0,0,1,11.32-11.32L112,148.69l50.34-50.35A8,8,0,0,1,173.66,98.34ZM232,128A104,104,0,1,1,128,24,104.11,104.11,0,0,1,232,128Zm-16,0a88,88,0,1,0-88,88A88.1,88.1,0,0,0,216,128Z"],
  "🗑": ["trash", "M200,56V208a8,8,0,0,1-8,8H64a8,8,0,0,1-8-8V56Z", "M216,48H176V40a24,24,0,0,0-24-24H104A24,24,0,0,0,80,40v8H40a8,8,0,0,0,0,16h8V208a16,16,0,0,0,16,16H192a16,16,0,0,0,16-16V64h8a8,8,0,0,0,0-16ZM96,40a8,8,0,0,1,8-8h48a8,8,0,0,1,8,8v8H96Zm96,168H64V64H192ZM112,104v64a8,8,0,0,1-16,0V104a8,8,0,0,1,16,0Zm48,0v64a8,8,0,0,1-16,0V104a8,8,0,0,1,16,0Z"],
  "🕘": ["clock-counter-clockwise", "M216,128a88,88,0,1,1-88-88A88,88,0,0,1,216,128Z", "M136,80v43.47l36.12,21.67a8,8,0,0,1-8.24,13.72l-40-24A8,8,0,0,1,120,128V80a8,8,0,0,1,16,0Zm-8-48A95.44,95.44,0,0,0,60.08,60.15C52.81,67.51,46.35,74.59,40,82V64a8,8,0,0,0-16,0v40a8,8,0,0,0,8,8H72a8,8,0,0,0,0-16H49c7.15-8.42,14.27-16.35,22.39-24.57a80,80,0,1,1,1.66,114.75,8,8,0,1,0-11,11.64A96,96,0,1,0,128,32Z"],
  "❌": ["x-circle", "M224,128a96,96,0,1,1-96-96A96,96,0,0,1,224,128Z", "M165.66,101.66,139.31,128l26.35,26.34a8,8,0,0,1-11.32,11.32L128,139.31l-26.34,26.35a8,8,0,0,1-11.32-11.32L116.69,128,90.34,101.66a8,8,0,0,1,11.32-11.32L128,116.69l26.34-26.35a8,8,0,0,1,11.32,11.32ZM232,128A104,104,0,1,1,128,24,104.11,104.11,0,0,1,232,128Zm-16,0a88,88,0,1,0-88,88A88.1,88.1,0,0,0,216,128Z"],
  "💾": ["floppy-disk", "M216,83.31V208a8,8,0,0,1-8,8H176V152a8,8,0,0,0-8-8H88a8,8,0,0,0-8,8v64H48a8,8,0,0,1-8-8V48a8,8,0,0,1,8-8H172.69a8,8,0,0,1,5.65,2.34l35.32,35.32A8,8,0,0,1,216,83.31Z", "M219.31,72,184,36.69A15.86,15.86,0,0,0,172.69,32H48A16,16,0,0,0,32,48V208a16,16,0,0,0,16,16H208a16,16,0,0,0,16-16V83.31A15.86,15.86,0,0,0,219.31,72ZM168,208H88V152h80Zm40,0H184V152a16,16,0,0,0-16-16H88a16,16,0,0,0-16,16v56H48V48H172.69L208,83.31ZM160,72a8,8,0,0,1-8,8H96a8,8,0,0,1,0-16h56A8,8,0,0,1,160,72Z"],
  "🎓": ["graduation-cap", "M216,113.07v53.22a8,8,0,0,1-2,5.31c-11.3,12.59-38.9,36.4-86,36.4s-74.68-23.81-86-36.4a8,8,0,0,1-2-5.31V113.07L128,160Z", "M251.76,88.94l-120-64a8,8,0,0,0-7.52,0l-120,64a8,8,0,0,0,0,14.12L32,117.87v48.42a15.91,15.91,0,0,0,4.06,10.65C49.16,191.53,78.51,216,128,216a130,130,0,0,0,48-8.76V240a8,8,0,0,0,16,0V199.51a115.63,115.63,0,0,0,27.94-22.57A15.91,15.91,0,0,0,224,166.29V117.87l27.76-14.81a8,8,0,0,0,0-14.12ZM128,200c-43.27,0-68.72-21.14-80-33.71V126.4l76.24,40.66a8,8,0,0,0,7.52,0L176,143.47v46.34C163.4,195.69,147.52,200,128,200Zm80-33.75a97.83,97.83,0,0,1-16,14.25V134.93l16-8.53ZM188,118.94l-.22-.13-56-29.87a8,8,0,0,0-7.52,14.12L171,128l-43,22.93L25,96,128,41.07,231,96Z"],
  "💡": ["lightbulb", "M208,104a79.86,79.86,0,0,1-30.59,62.92A24.29,24.29,0,0,0,168,186v6a8,8,0,0,1-8,8H96a8,8,0,0,1-8-8v-6a24.11,24.11,0,0,0-9.3-19A79.87,79.87,0,0,1,48,104.45C47.76,61.09,82.72,25,126.07,24A80,80,0,0,1,208,104Z", "M176,232a8,8,0,0,1-8,8H88a8,8,0,0,1,0-16h80A8,8,0,0,1,176,232Zm40-128a87.55,87.55,0,0,1-33.64,69.21A16.24,16.24,0,0,0,176,186v6a16,16,0,0,1-16,16H96a16,16,0,0,1-16-16v-6a16,16,0,0,0-6.23-12.66A87.59,87.59,0,0,1,40,104.49C39.74,56.83,78.26,17.14,125.88,16A88,88,0,0,1,216,104Zm-16,0a72,72,0,0,0-73.74-72c-39,.92-70.47,33.39-70.26,72.39a71.65,71.65,0,0,0,27.64,56.3A32,32,0,0,1,96,186v6h64v-6a32.15,32.15,0,0,1,12.47-25.35A71.65,71.65,0,0,0,200,104Zm-16.11-9.34a57.6,57.6,0,0,0-46.56-46.55,8,8,0,0,0-2.66,15.78c16.57,2.79,30.63,16.85,33.44,33.45A8,8,0,0,0,176,104a9,9,0,0,0,1.35-.11A8,8,0,0,0,183.89,94.66Z"],
  "💬": ["chat-circle-dots", "M224,128A96,96,0,0,1,79.93,211.11h0L42.54,223.58a8,8,0,0,1-10.12-10.12l12.47-37.39h0A96,96,0,1,1,224,128Z", "M128,24A104,104,0,0,0,36.18,176.88L24.83,210.93a16,16,0,0,0,20.24,20.24l34.05-11.35A104,104,0,1,0,128,24Zm0,192a87.87,87.87,0,0,1-44.06-11.81,8,8,0,0,0-4-1.08,7.85,7.85,0,0,0-2.53.42L40,216,52.47,178.6a8,8,0,0,0-.66-6.54A88,88,0,1,1,128,216Zm12-88a12,12,0,1,1-12-12A12,12,0,0,1,140,128Zm-44,0a12,12,0,1,1-12-12A12,12,0,0,1,96,128Zm88,0a12,12,0,1,1-12-12A12,12,0,0,1,184,128Z"],
  "📚": ["books", "M48,72h64V184H48ZM190.64,38.39a8,8,0,0,0-9.5-6.21l-46.81,10a8.07,8.07,0,0,0-6.15,9.57L139.79,107l62.46-13.42Z", "M231.65,194.55,198.46,36.75a16,16,0,0,0-19-12.39L132.65,34.42a16.08,16.08,0,0,0-12.3,19l33.19,157.8A16,16,0,0,0,169.16,224a16.25,16.25,0,0,0,3.38-.36l46.81-10.06A16.09,16.09,0,0,0,231.65,194.55ZM136,50.15c0-.06,0-.09,0-.09l46.8-10,3.33,15.87L139.33,66Zm6.62,31.47,46.82-10.05,3.34,15.9L146,97.53Zm6.64,31.57,46.82-10.06,13.3,63.24-46.82,10.06ZM216,197.94l-46.8,10-3.33-15.87L212.67,182,216,197.85C216,197.91,216,197.94,216,197.94ZM104,32H56A16,16,0,0,0,40,48V208a16,16,0,0,0,16,16h48a16,16,0,0,0,16-16V48A16,16,0,0,0,104,32ZM56,48h48V64H56Zm0,32h48v96H56Zm48,128H56V192h48v16Z"],
  "📄": ["file-text", "M208,88H152V32Z", "M213.66,82.34l-56-56A8,8,0,0,0,152,24H56A16,16,0,0,0,40,40V216a16,16,0,0,0,16,16H200a16,16,0,0,0,16-16V88A8,8,0,0,0,213.66,82.34ZM160,51.31,188.69,80H160ZM200,216H56V40h88V88a8,8,0,0,0,8,8h48V216Zm-32-80a8,8,0,0,1-8,8H96a8,8,0,0,1,0-16h64A8,8,0,0,1,168,136Zm0,32a8,8,0,0,1-8,8H96a8,8,0,0,1,0-16h64A8,8,0,0,1,168,168Z"],
  "📌": ["push-pin", "M229.66,98.34,172.39,155.8c11.46,22.93-1.72,45.86-10.11,57a8,8,0,0,1-12,.83L42.34,105.76A8,8,0,0,1,43,93.85c29.65-23.92,57.4-10,57.4-10l57.27-57.46a8,8,0,0,1,11.31,0L229.66,87A8,8,0,0,1,229.66,98.34Z", "M235.32,81.37,174.63,20.69a16,16,0,0,0-22.63,0L98.37,74.49c-10.66-3.34-35-7.37-60.4,13.14a16,16,0,0,0-1.29,23.78L85,159.71,42.34,202.34a8,8,0,0,0,11.32,11.32L96.29,171l48.29,48.29A16,16,0,0,0,155.9,224c.38,0,.75,0,1.13,0a15.93,15.93,0,0,0,11.64-6.33c19.64-26.1,17.75-47.32,13.19-60L235.33,104A16,16,0,0,0,235.32,81.37ZM224,92.69h0l-57.27,57.46a8,8,0,0,0-1.49,9.22c9.46,18.93-1.8,38.59-9.34,48.62L48,100.08c12.08-9.74,23.64-12.31,32.48-12.31A40.13,40.13,0,0,1,96.81,91a8,8,0,0,0,9.25-1.51L163.32,32,224,92.68Z"],
  "⚠": ["warning", "M215.46,216H40.54C27.92,216,20,202.79,26.13,192.09L113.59,40.22c6.3-11,22.52-11,28.82,0l87.46,151.87C236,202.79,228.08,216,215.46,216Z", "M236.8,188.09,149.35,36.22h0a24.76,24.76,0,0,0-42.7,0L19.2,188.09a23.51,23.51,0,0,0,0,23.72A24.35,24.35,0,0,0,40.55,224h174.9a24.35,24.35,0,0,0,21.33-12.19A23.51,23.51,0,0,0,236.8,188.09ZM222.93,203.8a8.5,8.5,0,0,1-7.48,4.2H40.55a8.5,8.5,0,0,1-7.48-4.2,7.59,7.59,0,0,1,0-7.72L120.52,44.21a8.75,8.75,0,0,1,15,0l87.45,151.87A7.59,7.59,0,0,1,222.93,203.8ZM120,144V104a8,8,0,0,1,16,0v40a8,8,0,0,1-16,0Zm20,36a12,12,0,1,1-12-12A12,12,0,0,1,140,180Z"],
  "🔗": ["link", "M218.34,119.6,183.6,154.34a46.58,46.58,0,0,1-44.31,12.26c-.31.34-.62.67-.95,1L103.6,202.34A46.63,46.63,0,1,1,37.66,136.4L72.4,101.66A46.6,46.6,0,0,1,116.71,89.4c.31-.34.62-.67,1-1L152.4,53.66a46.63,46.63,0,0,1,65.94,65.94Z", "M240,88.23a54.43,54.43,0,0,1-16,37L189.25,160a54.27,54.27,0,0,1-38.63,16h-.05A54.63,54.63,0,0,1,96,119.84a8,8,0,0,1,16,.45A38.62,38.62,0,0,0,150.58,160h0a38.39,38.39,0,0,0,27.31-11.31l34.75-34.75a38.63,38.63,0,0,0-54.63-54.63l-11,11A8,8,0,0,1,135.7,59l11-11A54.65,54.65,0,0,1,224,48,54.86,54.86,0,0,1,240,88.23ZM109,185.66l-11,11A38.41,38.41,0,0,1,70.6,208h0a38.63,38.63,0,0,1-27.29-65.94L78,107.31A38.63,38.63,0,0,1,144,135.71a8,8,0,0,0,7.78,8.22H152a8,8,0,0,0,8-7.78A54.86,54.86,0,0,0,144,96a54.65,54.65,0,0,0-77.27,0L32,130.75A54.62,54.62,0,0,0,70.56,224h0a54.28,54.28,0,0,0,38.64-16l11-11A8,8,0,0,0,109,185.66Z"],
  "🌅": ["sun-horizon", "M192,144a64.33,64.33,0,0,1-2,16H66a64,64,0,1,1,126-16Z", "M240,152H199.55a73.54,73.54,0,0,0,.45-8,72,72,0,0,0-144,0,73.54,73.54,0,0,0,.45,8H16a8,8,0,0,0,0,16H240a8,8,0,0,0,0-16ZM72,144a56,56,0,1,1,111.41,8H72.59A56.13,56.13,0,0,1,72,144Zm144,56a8,8,0,0,1-8,8H48a8,8,0,0,1,0-16H208A8,8,0,0,1,216,200ZM72.84,43.58a8,8,0,0,1,14.32-7.16l8,16a8,8,0,0,1-14.32,7.16Zm-56,48.84a8,8,0,0,1,10.74-3.57l16,8a8,8,0,0,1-7.16,14.31l-16-8A8,8,0,0,1,16.84,92.42Zm192,15.16a8,8,0,0,1,3.58-10.73l16-8a8,8,0,1,1,7.16,14.31l-16,8a8,8,0,0,1-10.74-3.58Zm-48-55.16,8-16a8,8,0,0,1,14.32,7.16l-8,16a8,8,0,1,1-14.32-7.16Z"],
  "🔄": ["arrows-clockwise", "M216,128a88,88,0,1,1-88-88A88,88,0,0,1,216,128Z", "M224,48V96a8,8,0,0,1-8,8H168a8,8,0,0,1,0-16h28.69L182.06,73.37a79.56,79.56,0,0,0-56.13-23.43h-.45A79.52,79.52,0,0,0,69.59,72.71,8,8,0,0,1,58.41,61.27a96,96,0,0,1,135,.79L208,76.69V48a8,8,0,0,1,16,0ZM186.41,183.29a80,80,0,0,1-112.47-.66L59.31,168H88a8,8,0,0,0,0-16H40a8,8,0,0,0-8,8v48a8,8,0,0,0,16,0V179.31l14.63,14.63A95.43,95.43,0,0,0,130,222.06h.53a95.36,95.36,0,0,0,67.07-27.33,8,8,0,0,0-11.18-11.44Z"],
  "☁": ["cloud", "M240,128a80,80,0,0,1-80,80H72A56,56,0,1,1,85.92,97.74l0,.1A80,80,0,0,1,240,128Z", "M160,40A88.09,88.09,0,0,0,81.29,88.67,64,64,0,1,0,72,216h88a88,88,0,0,0,0-176Zm0,160H72a48,48,0,0,1,0-96c1.1,0,2.2,0,3.29.11A88,88,0,0,0,72,128a8,8,0,0,0,16,0,72,72,0,1,1,72,72Z"],
  "🖼": ["image", "M224,56V178.06l-39.72-39.72a8,8,0,0,0-11.31,0L147.31,164,97.66,114.34a8,8,0,0,0-11.32,0L32,168.69V56a8,8,0,0,1,8-8H216A8,8,0,0,1,224,56Z", "M216,40H40A16,16,0,0,0,24,56V200a16,16,0,0,0,16,16H216a16,16,0,0,0,16-16V56A16,16,0,0,0,216,40Zm0,16V158.75l-26.07-26.06a16,16,0,0,0-22.63,0l-20,20-44-44a16,16,0,0,0-22.62,0L40,149.37V56ZM40,172l52-52,80,80H40Zm176,28H194.63l-36-36,20-20L216,181.38V200ZM144,100a12,12,0,1,1,12,12A12,12,0,0,1,144,100Z"],
  "📎": ["paperclip", "M180.75,104.75,204,128l-82.06,81.94a48,48,0,0,1-67.88-67.88L153.37,41.37a32,32,0,0,1,45.26,45.26Z", "M209.66,122.34a8,8,0,0,1,0,11.32l-82.05,82a56,56,0,0,1-79.2-79.21L147.67,35.73a40,40,0,1,1,56.61,56.55L105,193A24,24,0,1,1,71,159L154.3,74.38A8,8,0,1,1,165.7,85.6L82.39,170.31a8,8,0,1,0,11.27,11.36L192.93,81A24,24,0,1,0,159,47L59.76,147.68a40,40,0,1,0,56.53,56.62l82.06-82A8,8,0,0,1,209.66,122.34Z"],
  "🎬": ["film-slate", "M67.71,64.59l47.79,27.6L40.43,112,32.27,82a7.76,7.76,0,0,1,5.58-9.52ZM199.84,37.76a7.9,7.9,0,0,0-9.66-5.49L126.61,49.05,174.4,76.64,208,67.77Z", "M216,104H102.09L210,75.51a8,8,0,0,0,5.68-9.84l-8.16-30a15.93,15.93,0,0,0-19.42-11.13L35.81,64.74a15.75,15.75,0,0,0-9.7,7.4,15.51,15.51,0,0,0-1.55,12L32,111.56c0,.14,0,.29,0,.44v88a16,16,0,0,0,16,16H208a16,16,0,0,0,16-16V112A8,8,0,0,0,216,104ZM192.16,40l6,22.07-22.62,6L147.42,51.83Zm-66.69,17.6,28.12,16.24-36.94,9.75L88.53,67.37Zm-79.4,44.62-6-22.08,26.5-7L94.69,89.4ZM208,200H48V120H208v80Z"],
  "📓": ["notebook", "M80,40V216H48a8,8,0,0,1-8-8V48a8,8,0,0,1,8-8Z", "M184,112a8,8,0,0,1-8,8H112a8,8,0,0,1,0-16h64A8,8,0,0,1,184,112Zm-8,24H112a8,8,0,0,0,0,16h64a8,8,0,0,0,0-16Zm48-88V208a16,16,0,0,1-16,16H48a16,16,0,0,1-16-16V48A16,16,0,0,1,48,32H208A16,16,0,0,1,224,48ZM48,208H72V48H48Zm160,0V48H88V208H208Z"],
  "🌦": ["cloud-sun", "M139.84,84.41v0a68.22,68.22,0,0,0-41.65,46v-.11a44.08,44.08,0,0,0-38.54,5h0a48,48,0,1,1,80.19-50.94Z", "M164,72a76.2,76.2,0,0,0-20.26,2.73,55.63,55.63,0,0,0-9.41-11.54l9.51-13.57a8,8,0,1,0-13.11-9.18L121.22,54A55.9,55.9,0,0,0,96,48c-.58,0-1.16,0-1.74,0L91.37,31.71a8,8,0,1,0-15.75,2.77L78.5,50.82A56.1,56.1,0,0,0,55.23,65.67L41.61,56.14a8,8,0,1,0-9.17,13.11L46,78.77A55.55,55.55,0,0,0,40,104c0,.57,0,1.15,0,1.72L23.71,108.6a8,8,0,0,0,1.38,15.88,8.24,8.24,0,0,0,1.39-.12l16.32-2.88a55.74,55.74,0,0,0,5.86,12.42A52,52,0,0,0,84,224h80a76,76,0,0,0,0-152ZM56,104a40,40,0,0,1,72.54-23.24,76.26,76.26,0,0,0-35.62,40,52.14,52.14,0,0,0-31,4.17A40,40,0,0,1,56,104ZM164,208H84a36,36,0,1,1,4.78-71.69c-.37,2.37-.63,4.79-.77,7.23a8,8,0,0,0,16,.92,58.91,58.91,0,0,1,1.88-11.81c0-.16.09-.32.12-.48A60.06,60.06,0,1,1,164,208Z"],
  "💱": ["currency-circle-dollar", "M224,128a96,96,0,1,1-96-96A96,96,0,0,1,224,128Z", "M128,24A104,104,0,1,0,232,128,104.11,104.11,0,0,0,128,24Zm0,192a88,88,0,1,1,88-88A88.1,88.1,0,0,1,128,216Zm40-68a28,28,0,0,1-28,28h-4v8a8,8,0,0,1-16,0v-8H104a8,8,0,0,1,0-16h36a12,12,0,0,0,0-24H116a28,28,0,0,1,0-56h4V72a8,8,0,0,1,16,0v8h16a8,8,0,0,1,0,16H116a12,12,0,0,0,0,24h24A28,28,0,0,1,168,148Z"],
  "₿": ["currency-btc", "M200,160a40,40,0,0,1-40,40H88V48h60a36,36,0,0,1,0,72h12A40,40,0,0,1,200,160Z", "M178.48,115.7A44,44,0,0,0,152,40.19V24a8,8,0,0,0-16,0V40H120V24a8,8,0,0,0-16,0V40H72a8,8,0,0,0,0,16h8V192H72a8,8,0,0,0,0,16h32v16a8,8,0,0,0,16,0V208h16v16a8,8,0,0,0,16,0V208h8a48,48,0,0,0,18.48-92.3ZM96,56h52a28,28,0,0,1,0,56H96Zm64,136H96V128h64a32,32,0,0,1,0,64Z"],
  "🎌": ["television-simple", "M224,80V200a8,8,0,0,1-8,8H40a8,8,0,0,1-8-8V80a8,8,0,0,1,8-8H216A8,8,0,0,1,224,80Z", "M216,64H147.31l34.35-34.34a8,8,0,1,0-11.32-11.32L128,60.69,85.66,18.34A8,8,0,0,0,74.34,29.66L108.69,64H40A16,16,0,0,0,24,80V200a16,16,0,0,0,16,16H216a16,16,0,0,0,16-16V80A16,16,0,0,0,216,64Zm0,136H40V80H216V200Z"],
  "📖": ["book-open-text", "M232,56V200H160a32,32,0,0,0-32,32V88a32,32,0,0,1,32-32Z", "M232,48H160a40,40,0,0,0-32,16A40,40,0,0,0,96,48H24a8,8,0,0,0-8,8V200a8,8,0,0,0,8,8H96a24,24,0,0,1,24,24,8,8,0,0,0,16,0,24,24,0,0,1,24-24h72a8,8,0,0,0,8-8V56A8,8,0,0,0,232,48ZM96,192H32V64H96a24,24,0,0,1,24,24V200A39.81,39.81,0,0,0,96,192Zm128,0H160a39.81,39.81,0,0,0-24,8V88a24,24,0,0,1,24-24h64ZM160,88h40a8,8,0,0,1,0,16H160a8,8,0,0,1,0-16Zm48,40a8,8,0,0,1-8,8H160a8,8,0,0,1,0-16h40A8,8,0,0,1,208,128Zm0,32a8,8,0,0,1-8,8H160a8,8,0,0,1,0-16h40A8,8,0,0,1,208,160Z"],
  "👁": ["eye", "M128,56C48,56,16,128,16,128s32,72,112,72,112-72,112-72S208,56,128,56Zm0,112a40,40,0,1,1,40-40A40,40,0,0,1,128,168Z", "M247.31,124.76c-.35-.79-8.82-19.58-27.65-38.41C194.57,61.26,162.88,48,128,48S61.43,61.26,36.34,86.35C17.51,105.18,9,124,8.69,124.76a8,8,0,0,0,0,6.5c.35.79,8.82,19.57,27.65,38.4C61.43,194.74,93.12,208,128,208s66.57-13.26,91.66-38.34c18.83-18.83,27.3-37.61,27.65-38.4A8,8,0,0,0,247.31,124.76ZM128,192c-30.78,0-57.67-11.19-79.93-33.25A133.47,133.47,0,0,1,25,128,133.33,133.33,0,0,1,48.07,97.25C70.33,75.19,97.22,64,128,64s57.67,11.19,79.93,33.25A133.46,133.46,0,0,1,231.05,128C223.84,141.46,192.43,192,128,192Zm0-112a48,48,0,1,0,48,48A48.05,48.05,0,0,0,128,80Zm0,80a32,32,0,1,1,32-32A32,32,0,0,1,128,160Z"],
  "✏": ["pencil-simple", "M221.66,90.34,192,120,136,64l29.66-29.66a8,8,0,0,1,11.31,0L221.66,79A8,8,0,0,1,221.66,90.34Z", "M227.31,73.37,182.63,28.68a16,16,0,0,0-22.63,0L36.69,152A15.86,15.86,0,0,0,32,163.31V208a16,16,0,0,0,16,16H92.69A15.86,15.86,0,0,0,104,219.31L227.31,96a16,16,0,0,0,0-22.63ZM92.69,208H48V163.31l88-88L180.69,120ZM192,108.68,147.31,64l24-24L216,84.68Z"],
  "✂": ["scissors", "M40.2,95.8a28,28,0,1,1,39.6,0A28,28,0,0,1,40.2,95.8Zm0,64.4a28,28,0,1,0,39.6,0A28,28,0,0,0,40.2,160.2Z", "M157.73,113.13A8,8,0,0,1,159.82,102L227.48,55.7a8,8,0,0,1,9,13.21l-67.67,46.3a7.92,7.92,0,0,1-4.51,1.4A8,8,0,0,1,157.73,113.13Zm80.87,85.09a8,8,0,0,1-11.12,2.08L136,137.7,93.49,166.78a36,36,0,1,1-9-13.19L121.83,128,84.44,102.41a35.86,35.86,0,1,1,9-13.19l143,97.87A8,8,0,0,1,238.6,198.22ZM80,180a20,20,0,1,0-5.86,14.14A19.85,19.85,0,0,0,80,180ZM74.14,90.13a20,20,0,1,0-28.28,0A19.85,19.85,0,0,0,74.14,90.13Z"],
  "📋": ["clipboard-text", "M208,48V216a8,8,0,0,1-8,8H56a8,8,0,0,1-8-8V48a8,8,0,0,1,8-8H96a39.83,39.83,0,0,0-8,24v8h80V64a39.83,39.83,0,0,0-8-24h40A8,8,0,0,1,208,48Z", "M168,152a8,8,0,0,1-8,8H96a8,8,0,0,1,0-16h64A8,8,0,0,1,168,152Zm-8-40H96a8,8,0,0,0,0,16h64a8,8,0,0,0,0-16Zm56-64V216a16,16,0,0,1-16,16H56a16,16,0,0,1-16-16V48A16,16,0,0,1,56,32H92.26a47.92,47.92,0,0,1,71.48,0H200A16,16,0,0,1,216,48ZM96,64h64a32,32,0,0,0-64,0ZM200,48H173.25A47.93,47.93,0,0,1,176,64v8a8,8,0,0,1-8,8H88a8,8,0,0,1-8-8V64a47.93,47.93,0,0,1,2.75-16H56V216H200Z"],
  "☑": ["check-square", "M216,48V208a8,8,0,0,1-8,8H48a8,8,0,0,1-8-8V48a8,8,0,0,1,8-8H208A8,8,0,0,1,216,48Z", "M173.66,98.34a8,8,0,0,1,0,11.32l-56,56a8,8,0,0,1-11.32,0l-24-24a8,8,0,0,1,11.32-11.32L112,148.69l50.34-50.35A8,8,0,0,1,173.66,98.34ZM224,48V208a16,16,0,0,1-16,16H48a16,16,0,0,1-16-16V48A16,16,0,0,1,48,32H208A16,16,0,0,1,224,48ZM208,208V48H48V208H208Z"],
  "🧠": ["brain", "M240,124a48,48,0,0,1-32,45.27h0V176a40,40,0,0,1-80,0,40,40,0,0,1-80,0v-6.73h0a48,48,0,0,1,0-90.54V72a40,40,0,0,1,80,0,40,40,0,0,1,80,0v6.73A48,48,0,0,1,240,124Z", "M248,124a56.11,56.11,0,0,0-32-50.61V72a48,48,0,0,0-88-26.49A48,48,0,0,0,40,72v1.39a56,56,0,0,0,0,101.2V176a48,48,0,0,0,88,26.49A48,48,0,0,0,216,176v-1.41A56.09,56.09,0,0,0,248,124ZM88,208a32,32,0,0,1-31.81-28.56A55.87,55.87,0,0,0,64,180h8a8,8,0,0,0,0-16H64A40,40,0,0,1,50.67,86.27,8,8,0,0,0,56,78.73V72a32,32,0,0,1,64,0v68.26A47.8,47.8,0,0,0,88,128a8,8,0,0,0,0,16,32,32,0,0,1,0,64Zm104-44h-8a8,8,0,0,0,0,16h8a55.87,55.87,0,0,0,7.81-.56A32,32,0,1,1,168,144a8,8,0,0,0,0-16,47.8,47.8,0,0,0-32,12.26V72a32,32,0,0,1,64,0v6.73a8,8,0,0,0,5.33,7.54A40,40,0,0,1,192,164Zm16-52a8,8,0,0,1-8,8h-4a36,36,0,0,1-36-36V80a8,8,0,0,1,16,0v4a20,20,0,0,0,20,20h4A8,8,0,0,1,208,112ZM60,120H56a8,8,0,0,1,0-16h4A20,20,0,0,0,80,84V80a8,8,0,0,1,16,0v4A36,36,0,0,1,60,120Z"],
  "▶": ["play", "M228.23,134.69,84.15,222.81A8,8,0,0,1,72,216.12V39.88a8,8,0,0,1,12.15-6.69l144.08,88.12A7.82,7.82,0,0,1,228.23,134.69Z", "M232.4,114.49,88.32,26.35a16,16,0,0,0-16.2-.3A15.86,15.86,0,0,0,64,39.87V216.13A15.94,15.94,0,0,0,80,232a16.07,16.07,0,0,0,8.36-2.35L232.4,141.51a15.81,15.81,0,0,0,0-27ZM80,215.94V40l143.83,88Z"],
  "⚡": ["lightning", "M96,240l16-80L48,136,160,16,144,96l64,24Z", "M215.79,118.17a8,8,0,0,0-5-5.66L153.18,90.9l14.66-73.33a8,8,0,0,0-13.69-7l-112,120a8,8,0,0,0,3,13l57.63,21.61L88.16,238.43a8,8,0,0,0,13.69,7l112-120A8,8,0,0,0,215.79,118.17ZM109.37,214l10.47-52.38a8,8,0,0,0-5-9.06L62,132.71l84.62-90.66L136.16,94.43a8,8,0,0,0,5,9.06l52.8,19.8Z"],
  "🖥": ["desktop", "M224,64v88H32V64A16,16,0,0,1,48,48H208A16,16,0,0,1,224,64Z", "M208,40H48A24,24,0,0,0,24,64V176a24,24,0,0,0,24,24h72v16H96a8,8,0,0,0,0,16h64a8,8,0,0,0,0-16H136V200h72a24,24,0,0,0,24-24V64A24,24,0,0,0,208,40ZM48,56H208a8,8,0,0,1,8,8v80H40V64A8,8,0,0,1,48,56ZM208,184H48a8,8,0,0,1-8-8V160H216v16A8,8,0,0,1,208,184Z"],
  "💻": ["laptop", "M216,72V176H40V72A16,16,0,0,1,56,56H200A16,16,0,0,1,216,72Z", "M232,168h-8V72a24,24,0,0,0-24-24H56A24,24,0,0,0,32,72v96H24a8,8,0,0,0-8,8v16a24,24,0,0,0,24,24H216a24,24,0,0,0,24-24V176A8,8,0,0,0,232,168ZM48,72a8,8,0,0,1,8-8H200a8,8,0,0,1,8,8v96H48ZM224,192a8,8,0,0,1-8,8H40a8,8,0,0,1-8-8v-8H224ZM152,88a8,8,0,0,1-8,8H112a8,8,0,0,1,0-16h32A8,8,0,0,1,152,88Z"],
  "🗄": ["hard-drives", "M216,152v48a8,8,0,0,1-8,8H48a8,8,0,0,1-8-8V152a8,8,0,0,1,8-8H208A8,8,0,0,1,216,152ZM208,48H48a8,8,0,0,0-8,8v48a8,8,0,0,0,8,8H208a8,8,0,0,0,8-8V56A8,8,0,0,0,208,48Z", "M208,136H48a16,16,0,0,0-16,16v48a16,16,0,0,0,16,16H208a16,16,0,0,0,16-16V152A16,16,0,0,0,208,136Zm0,64H48V152H208v48Zm0-160H48A16,16,0,0,0,32,56v48a16,16,0,0,0,16,16H208a16,16,0,0,0,16-16V56A16,16,0,0,0,208,40Zm0,64H48V56H208v48ZM192,80a12,12,0,1,1-12-12A12,12,0,0,1,192,80Zm0,96a12,12,0,1,1-12-12A12,12,0,0,1,192,176Z"],
  "🔎": ["magnifying-glass", "M192,112a80,80,0,1,1-80-80A80,80,0,0,1,192,112Z", "M229.66,218.34,179.6,168.28a88.21,88.21,0,1,0-11.32,11.31l50.06,50.07a8,8,0,0,0,11.32-11.32ZM40,112a72,72,0,1,1,72,72A72.08,72.08,0,0,1,40,112Z"],
  "🕸": ["graph", "M152,128a24,24,0,1,1-24-24A24,24,0,0,1,152,128Z", "M200,152a31.84,31.84,0,0,0-19.53,6.68l-23.11-18A31.65,31.65,0,0,0,160,128c0-.74,0-1.48-.08-2.21l13.23-4.41A32,32,0,1,0,168,104c0,.74,0,1.48.08,2.21l-13.23,4.41A32,32,0,0,0,128,96a32.59,32.59,0,0,0-5.27.44L115.89,81A32,32,0,1,0,96,88a32.59,32.59,0,0,0,5.27-.44l6.84,15.4a31.92,31.92,0,0,0-8.57,39.64L73.83,165.44a32.06,32.06,0,1,0,10.63,12l25.71-22.84a31.91,31.91,0,0,0,37.36-1.24l23.11,18A31.65,31.65,0,0,0,168,184a32,32,0,1,0,32-32Zm0-64a16,16,0,1,1-16,16A16,16,0,0,1,200,88ZM80,56A16,16,0,1,1,96,72,16,16,0,0,1,80,56ZM56,208a16,16,0,1,1,16-16A16,16,0,0,1,56,208Zm56-80a16,16,0,1,1,16,16A16,16,0,0,1,112,128Zm88,72a16,16,0,1,1,16-16A16,16,0,0,1,200,200Z"],
  "🧰": ["toolbox", "M232,120v72a8,8,0,0,1-8,8H32a8,8,0,0,1-8-8V120Z", "M224,64H176V56a24,24,0,0,0-24-24H104A24,24,0,0,0,80,56v8H32A16,16,0,0,0,16,80V192a16,16,0,0,0,16,16H224a16,16,0,0,0,16-16V80A16,16,0,0,0,224,64ZM96,56a8,8,0,0,1,8-8h48a8,8,0,0,1,8,8v8H96ZM32,80H224v32H192v-8a8,8,0,0,0-16,0v8H80v-8a8,8,0,0,0-16,0v8H32ZM224,192H32V128H64v8a8,8,0,0,0,16,0v-8h96v8a8,8,0,0,0,16,0v-8h32v64Z"],
  "🛠": ["wrench", "M224,96a64,64,0,0,1-94.94,56L73,217A24,24,0,0,1,39,183L104,126.94a64,64,0,0,1,80-90.29L144,80l5.66,26.34L176,112l43.35-40A63.8,63.8,0,0,1,224,96Z", "M226.76,69a8,8,0,0,0-12.84-2.88l-40.3,37.19-17.23-3.7-3.7-17.23,37.19-40.3A8,8,0,0,0,187,29.24,72,72,0,0,0,88,96,72.34,72.34,0,0,0,94,124.94L33.79,177c-.15.12-.29.26-.43.39a32,32,0,0,0,45.26,45.26c.13-.13.27-.28.39-.42L131.06,162A72,72,0,0,0,232,96,71.56,71.56,0,0,0,226.76,69ZM160,152a56.14,56.14,0,0,1-27.07-7,8,8,0,0,0-9.92,1.77L67.11,211.51a16,16,0,0,1-22.62-22.62L109.18,133a8,8,0,0,0,1.77-9.93,56,56,0,0,1,58.36-82.31l-31.2,33.81a8,8,0,0,0-1.94,7.1L141.83,108a8,8,0,0,0,6.14,6.14l26.35,5.66a8,8,0,0,0,7.1-1.94l33.81-31.2A56.06,56.06,0,0,1,160,152Z"],
};
const DRAWN = new Map(Object.entries(ART).flatMap(([all, art]) => [...all].map(e => [e, art])));
const EMOJI = `(${[...DRAWN.keys()].join("|")})\\uFE0F?`, THEIRS = ".brain-own, .brain-md, .brain-think, .brain-error, .brain-result-title, .brain-result-snip, .brain-result-path, textarea";
const SAID = { "check-circle": "OK", "x-circle": "Problem", warning: "Warning", lock: "Private", "house-line": "Local" };
function icon(doc, [name, soft, line]) {
  const make = (tag, attrs) => { const el = doc.createElementNS("http://www.w3.org/2000/svg", tag); for (const k in attrs) el.setAttribute(k, attrs[k]); return el; };
  const svg = make("svg", { viewBox: "0 0 256 256", class: "brain-ico is-" + name, ...(SAID[name] ? { role: "img", "aria-label": SAID[name] } : { "aria-hidden": "true" }) });
  if (soft) svg.append(make("path", { d: soft, class: "brain-soft" }));
  svg.append(make("path", { d: line }));
  return svg;
}
function drawIcons(root, firstOnly) {      // firstOnly: a message that may end with the name of a note
  if (!root || !new RegExp(EMOJI, "u").test(root.textContent || "")) return;
  const doc = root.ownerDocument, walk = doc.createTreeWalker(root, 4), found = [];
  for (let t = root.nodeType === 3 ? root : walk.nextNode(); t; t = walk.nextNode()) found.push(t);
  for (const t of found) {
    const at = t.parentElement; if (!at || at.closest(THEIRS)) continue;
    const bits = t.data.split(new RegExp((firstOnly ? "^" : "") + EMOJI, "gu")); if (bits.length < 2) continue;
    if (at.closest("option")) { t.data = bits.filter((_, i) => !(i % 2)).join("").trim(); continue; }      // a menu can only hold text
    t.replaceWith(...bits.map((x, i) => i % 2 ? icon(doc, DRAWN.get(x)) : x).filter(Boolean));
  }
}
function keepDrawn(el) {
  drawIcons(el);
  new MutationObserver(list => { for (const m of list) m.type === "characterData" ? drawIcons(m.target) : m.addedNodes.forEach(n => drawIcons(n)); })
    .observe(el, { childList: true, subtree: true, characterData: true });
}
class Notice extends PlainNotice {
  constructor(text, ms) { super(text, ms); drawIcons(this.noticeEl, true); }
}

const VIEW = "brain-chat";
const DEFAULTS = { url: "", token: "", backend: "auto", web: false };
const debounce = (fn, ms) => { let t; return (...a) => new Promise(res => { clearTimeout(t); t = setTimeout(() => res(fn(...a)), ms); }); };
// Shrink a photo before sending it to the AI (smaller and faster). Returns a data: URL.
const shrinkImage = (file, max = 1600) => new Promise((res, rej) => {
  const img = new Image(), url = URL.createObjectURL(file);
  img.onload = () => {
    const k = Math.min(1, max / Math.max(img.width, img.height)), c = document.createElement("canvas");
    c.width = Math.round(img.width * k); c.height = Math.round(img.height * k);
    c.getContext("2d").drawImage(img, 0, 0, c.width, c.height); URL.revokeObjectURL(url);
    res(c.toDataURL("image/jpeg", 0.85));
  };
  img.onerror = () => { URL.revokeObjectURL(url); rej(new Error("Can't read that picture")); };
  img.src = url;
});
const hex = n => [...crypto.getRandomValues(new Uint8Array(n))].map(x => x.toString(16).padStart(2, "0")).join("");
const newChatId = () => new Date().toISOString().slice(0, 19).replace(/[-:]/g, "").replace("T", "-") + "-" + hex(3);
const splitThink = text => {
  let think = "";
  const answer = text.replace(/<think>([\s\S]*?)(<\/think>|$)/g, (_, t) => { think += t; return ""; }).replace(/^\s+/, "");
  return { think: think.trim(), answer };
};

class BrainPlugin extends Plugin {
  async onload() {
    this.settings = Object.assign({}, DEFAULTS, await this.loadData());
    this.pins = [];  // 📌 notes kept in view for this chat
    this.chat = [];  // the current conversation (kept while Obsidian is open)
    this.chatId = null;  // its id on the NAS (every chat is kept there: "Chats")
    this.registerView(VIEW, leaf => new ChatView(leaf, this));
    this.addRibbonIcon("brain-circuit", "Brain Chat", () => this.openChat());
    this.addCommand({ id: "open-chat", name: "Open Brain Chat", callback: () => this.openChat() });
    this.addCommand({ id: "search", name: "Search by meaning", callback: () => new SearchModal(this).open() });
    this.addCommand({
      id: "similar", name: "Show notes similar to this one",
      checkCallback: checking => {
        const f = this.app.workspace.getActiveFile();
        if (!f || f.extension !== "md") return false;
        if (!checking) this.showSimilar(f);
        return true;
      },
    });
    this.addCommand({
      id: "remember", name: "Remember something (memory for your AI)",
      callback: () => new TextModal(this.app, "Remember", "A fact your AI should know, e.g. “I prefer short answers”", async text => {
        const r = await this.api("POST", "remember", { text });
        new Notice("🧠 Remembered → " + r.path);
      }).open(),
    });
    this.addCommand({ id: "status", name: "Check brain status", callback: () => this.showStatus() });
    this.addCommand({ id: "chats", name: "Open a past chat", callback: () => this.showChats() });
    this.addCommand({
      id: "history", name: "Version history of this note",
      checkCallback: checking => {
        const f = this.app.workspace.getActiveFile();
        if (!f || f.extension !== "md") return false;
        if (!checking) this.showHistory(f.path);
        return true;
      },
    });
    this.addCommand({ id: "deleted", name: "Restore a deleted note", callback: () => this.showDeleted() });
    this.addCommand({
      id: "digest", name: "Write this week's digest now",
      callback: async () => {
        new Notice("🧠 Writing your weekly digest… (the AI can take a minute)");
        try { const r = await this.api("POST", "digest", {}); this.openNote(r.path); } catch (e) { new Notice("🧠 " + e.message); }
      },
    });
    this.addCommand({
      id: "backup", name: "Back up the brain now",
      callback: async () => {
        try { const r = await this.api("POST", "backup"); new Notice("🧠 Backup saved: " + r.path.split("/").pop()); } catch (e) { new Notice("🧠 " + e.message); }
      },
    });
    this.addSettingTab(new BrainSettings(this.app, this));
    this.statusEl = this.addStatusBarItem();  keepDrawn(this.statusEl);
    this.statusEl.addClass("brain-status");
    this.statusEl.onClickEvent(() => this.showStatus());
    this.app.workspace.onLayoutReady(() => this.refreshStatus());
    this.registerInterval(window.setInterval(() => this.refreshStatus(), 120000));
  }

  onunload() { this.app.workspace.detachLeavesOfType(VIEW); }

  async saveSettings() { await this.saveData(this.settings); this.refreshStatus(); }
  base() { return (this.settings.url || "").trim().replace(/\/+$/, ""); }
  headers() { return { "Content-Type": "application/json", Authorization: "Bearer " + (this.settings.token || "").trim() }; }

  async api(method, route, body) {
    if (!this.base()) throw new Error("Set your brain's address in Settings → Brain.");
    let r;
    try {
      r = await requestUrl({ url: `${this.base()}/api/${route}`, method, headers: this.headers(),
                             body: body === undefined ? undefined : JSON.stringify(body), throw: false });
    } catch (e) { throw new Error("Can't reach your brain at " + this.base() + ". Is the NAS on, and are you on your home network or Tailscale?"); }
    let data = {};
    try { data = r.json; } catch (e) { }
    if (r.status === 401) throw new Error("The token was refused. Check it in Settings → Brain.");
    if (r.status >= 400) throw new Error((data && data.error) || "Brain error " + r.status);
    return data;
  }

  async refreshStatus() {
    if (!this.statusEl) return;
    if (!this.base()) { this.statusEl.setText("🧠 set up"); this.statusEl.title = "Brain: add your server address in Settings → Brain"; return; }
    try {
      const info = await this.api("GET", "info");
      this.statusEl.setText("🧠 ●");
      this.statusEl.title = `Brain ${info.version}: connected` + (info.meaning ? " · meaning search on" : "");
      this.statusEl.removeClass("is-off");
    } catch (e) {
      this.statusEl.setText("🧠 ○");
      this.statusEl.title = "Brain: " + e.message;
      this.statusEl.addClass("is-off");
    }
  }

  async openChat() {
    let leaf = this.app.workspace.getLeavesOfType(VIEW)[0];
    if (!leaf) { leaf = this.app.workspace.getRightLeaf(false); await leaf.setViewState({ type: VIEW, active: true }); }
    this.app.workspace.revealLeaf(leaf);
  }

  openNote(path) {
    const file = this.app.vault.getAbstractFileByPath(path);
    if (file instanceof TFile) this.app.workspace.getLeaf(false).openFile(file);
    else this.app.workspace.openLinkText(path.replace(/\.md$/, ""), "", false);
  }

  async showSimilar(file) {
    try {
      const c = await this.api("GET", "connections?path=" + encodeURIComponent(file.path));
      new ListModal(this, `Connected to “${c.title}”`, [
        ...c.similar.slice(0, 8).map(s => ({ path: s.path, title: s.title, note: Math.round(s.score * 100) + "% similar" + (s.why?.length ? " · " + s.why.join(", ") : "") })),
        ...c.linked_from.map(p => ({ path: p, title: p.split("/").pop().replace(/\.md$/, ""), note: "links here" })),
      ]).open();
    } catch (e) { new Notice("🧠 " + e.message); }
  }

  async showHistory(path) {
    try {
      const { versions } = await this.api("GET", "history?path=" + encodeURIComponent(path));
      if (!versions.length) { new Notice("🧠 No saved versions of this note yet."); return; }
      new HistoryModal(this, path, versions).open();
    } catch (e) { new Notice("🧠 " + e.message); }
  }

  async showDeleted() {
    try {
      const { notes } = await this.api("GET", "history/deleted");
      if (!notes.length) { new Notice("🧠 Nothing has been deleted."); return; }
      new DeletedModal(this, notes).open();
    } catch (e) { new Notice("🧠 " + e.message); }
  }

  async showStatus() {
    try {
      const { checks } = await this.api("GET", "doctor");
      new StatusModal(this.app, checks).open();
    } catch (e) { new Notice("🧠 " + e.message, 8000); }
  }

  async showChats() {
    try {
      const { chats } = await this.api("GET", "chats");
      new ChatsModal(this, chats).open();
    } catch (e) { new Notice("🧠 " + e.message); }
  }

  async openChat_(id) {
    const c = await this.api("GET", "chats/one?id=" + encodeURIComponent(id));
    this.chat = c.messages.map(m => Object.assign({}, m, { tools: [] }));
    this.chatId = c.id; this.chatVer = c.updated; this.pins = c.pins || [];
    await this.openChat();
    this.app.workspace.getLeavesOfType(VIEW).forEach(l => l.view.render && l.view.render());
  }

  // Keep the conversation on the NAS so it can be reopened on any device (pictures aren't kept).
  // `job`: the answer it ends with (see chatStream).
  async storeChat(job) {
    const msgs = this.chat.filter(m => (m.content || "").trim() || (m.images || []).length || m.pics)
      .map(m => ({ role: m.role, content: m.role === "assistant" ? splitThink(m.content || "").answer : m.content,
                   pics: (m.images || []).length || m.pics || 0, via: m.via, sources: m.sources, error: m.error, cut: m.cut, speed: m.speed }));
    if (!msgs.some(m => m.role === "user")) return;
    const id = this.chatId;
    try { const r = await this.api("PUT", "chats", { id, base: this.chatVer, job, messages: msgs, backend: this.settings.backend, pins: this.pins });
      if (this.chatId !== id) return;          // another chat was opened meanwhile
      this.chatId = r.id; this.chatVer = r.updated;
      if (r.messages && !this.app.workspace.getLeavesOfType(VIEW).some(l => l.view.busy)) {      // another device added to this chat
        this.chat = r.messages.map(m => Object.assign({}, m, { tools: [] }));
        this.app.workspace.getLeavesOfType(VIEW).forEach(l => l.view.render && l.view.render());
      }
    } catch (e) { }
  }

  /* Brain Chat. Streams word by word where the platform allows it (desktop);
     otherwise (e.g. some phones) the whole answer arrives at once.
     The NAS keeps writing when the connection drops, and every event has a number: asking again with the same
     `job` gives the rest of the same answer. Never ask without it, or the AI answers (and does things) twice. */
  async chatStream(messages, onEvent, signal, more, job) {
    if (!this.chatId) this.chatId = newChatId();
    const ask = JSON.stringify({ job, base: this.chatVer, messages, backend: this.settings.backend, web: !!(this.settings.web && this.webOk), teach: !!this.settings.teach, id: this.chatId, continue: !!more, pins: this.pins });
    let got = 0, over = false, heard = false;
    const body = () => got ? JSON.stringify({ job, from: got }) : ask;
    const handleText = text => {
      for (const block of text.split("\n\n")) {
        const line = block.trim();
        if (!line.startsWith("data:")) continue;
        let ev; try { ev = JSON.parse(line.slice(5)); } catch (e) { continue; }
        heard = true;
        if (ev.n) { if (ev.n <= got) continue; got = ev.n; }
        if (ev.type === "end") { over = true; continue; }
        onEvent(ev);
      }
    };
    const stop = () => { this.api("POST", "chat/stop", { job }).catch(() => { }); };
    if (signal) signal.addEventListener("abort", stop);
    const stopped = () => { if (signal && signal.aborted) { const e = new Error("Stopped"); e.name = "AbortError"; throw e; } };
    const final = m => Object.assign(new Error(m), { final: true });
    const check = (status, error) => {
      if (status === 401) throw final("The token was refused. Check it in Settings → Brain.");
      if (status >= 400) throw final(error || "Brain error " + status);
    };
    try {
      try {
        const r = await fetch(`${this.base()}/api/chat`, { method: "POST", headers: this.headers(), body: body(), signal });
        check(r.status, r.ok ? "" : (await r.json().catch(() => ({}))).error);
        const reader = r.body.getReader(), dec = new TextDecoder();
        let buf = "";
        for (;;) {
          const { value, done } = await reader.read();
          if (done) break;
          buf += dec.decode(value, { stream: true });
          const cut = buf.lastIndexOf("\n\n");
          if (cut >= 0) { handleText(buf.slice(0, cut)); buf = buf.slice(cut + 2); }
        }
        handleText(buf);
        if (over || (heard && !got)) return;      // an older brain doesn't number its events
      } catch (e) {
        stopped();
        if (e.final || (heard && !got)) throw e;
      }
      // the connection dropped, or fetch is blocked (CORS / plain http on mobile): get the rest with Obsidian's request, without live streaming
      for (let n = 0; !over; n++) {
        if (n) await new Promise(r => setTimeout(r, Math.min(8000, 1000 * 2 ** n)));
        stopped();
        let r; try { r = await requestUrl({ url: `${this.base()}/api/chat`, method: "POST", headers: this.headers(), body: body(), throw: false }); }
        catch (e) { if (n < 6) continue; throw final("Lost the connection to your brain. The answer is kept in Chats when it's ready."); }
        stopped();
        let error = ""; if (r.status >= 400) try { error = r.json.error; } catch (e) { }
        check(r.status, error);
        handleText(r.text);
        if (!over && heard && !got) return;
        if (n >= 6) throw final("Lost the connection to your brain. The answer is kept in Chats when it's ready.");
      }
    } finally { if (signal) signal.removeEventListener("abort", stop); }
  }
}

/* ------------------------------------------------------------------ chat panel */
class ChatView extends ItemView {
  constructor(leaf, plugin) { super(leaf); this.plugin = plugin; this.busy = false; this.abort = null; }
  getViewType() { return VIEW; }
  getDisplayText() { return "Brain Chat"; }
  getIcon() { return "brain-circuit"; }

  async onOpen() {
    const root = this.containerEl.children[1];
    root.empty(); root.addClass("brain-chat"); keepDrawn(root);
    const top = root.createDiv("brain-top");
    top.createSpan({ text: "Brain Chat", cls: "brain-title" });
    this.modelSel = top.createEl("select", { cls: "dropdown brain-model", attr: { title: "Which AI answers" } });
    this.modelSel.onchange = async () => { this.plugin.settings.backend = this.modelSel.value; await this.plugin.saveSettings(); this.renderCloudNote(); };
    this.refreshModels();
    const newBtn = top.createEl("button", { text: "New", cls: "brain-small" });
    newBtn.onclick = () => { if (this.busy) this.abort && this.abort.abort(); this.plugin.chat = []; this.plugin.chatId = null; this.plugin.chatVer = 0; this.plugin.pins = []; this.render(); };
    const chatsBtn = top.createEl("button", { text: "Chats", cls: "brain-small" });
    chatsBtn.title = "Your past chats (kept on the NAS)";
    chatsBtn.onclick = () => this.plugin.showChats();
    const pinBtn = top.createEl("button", { text: "📌", cls: "brain-small", attr: { title: "Pin a note: the AI keeps it in view for this whole chat", "aria-label": "Pin a note" } });
    pinBtn.onclick = () => {
      if (this.plugin.pins.filter(p => !p.startsWith("pdf:")).length >= 3) { new Notice("🧠 Up to 3 notes can be pinned. Unpin one first."); return; }
      new PinModal(this.plugin, path => { if (!this.plugin.pins.includes(path)) this.plugin.pins.push(path); this.renderThumbs(); if (this.plugin.chat.length) this.plugin.storeChat(); }).open();
    };
    const saveBtn = top.createEl("button", { text: "Save", cls: "brain-small" });
    saveBtn.title = "Save this conversation as a note";
    saveBtn.onclick = async () => {
      if (!this.plugin.chat.length) return;
      try { const r = await this.plugin.api("POST", "chat/save", { messages: this.plugin.chat }); new Notice("🧠 Saved → " + r.path); }
      catch (e) { new Notice("🧠 " + e.message); }
    };
    this.cloudNote = root.createDiv("brain-cloud");
    this.list = root.createDiv("brain-msgs");
    this.pics = [];
    this.thumbs = root.createDiv("brain-thumbs");
    const form = root.createEl("form", { cls: "brain-compose" });
    const picBtn = form.createEl("button", { text: "📎", cls: "brain-pic", attr: { type: "button", title: "Attach a picture" } });
    const picIn = form.createEl("input", { attr: { type: "file", accept: "image/*", multiple: "" } });
    picIn.style.display = "none";
    picBtn.onclick = () => picIn.click();
    picIn.onchange = async () => { await this.addPics([...picIn.files]); picIn.value = ""; };
    this.webBtn = form.createEl("button", { text: "🌐", cls: "brain-pic brain-web", attr: { type: "button", title: "Let the AI search the web" } });
    this.webBtn.style.display = "none";
    this.webBtn.onclick = async () => {
      this.plugin.settings.web = !this.plugin.settings.web; await this.plugin.saveSettings(); this.paintWeb();
      new Notice(this.plugin.settings.web ? "🌐 Web search on: the AI can look things up" : "Web search off: answers come from your notes only");
    };
    this.teachBtn = form.createEl("button", { text: "🎓", cls: "brain-pic brain-web", attr: { type: "button", title: "Teach mode: learn something step by step" } });
    this.teachBtn.onclick = async () => {
      this.plugin.settings.teach = !this.plugin.settings.teach; await this.plugin.saveSettings(); this.paintWeb();
      new Notice(this.plugin.settings.teach ? "🎓 Teach mode on: say what you want to learn" : "Teach mode off");
    };
    this.plugin.api("GET", "info").then(i => { this.plugin.webOk = !!i.web_search; this.paintWeb(); }).catch(() => { });
    this.input = form.createEl("textarea", { attr: { rows: "2", placeholder: "Ask your brain…" } });
    this.paintWeb();
    this.input.addEventListener("paste", e => { const fs = [...(e.clipboardData?.files || [])]; if (fs.length) { e.preventDefault(); this.addPics(fs); } });
    this.send = form.createEl("button", { text: "Send", cls: "mod-cta", attr: { type: "submit" } });
    form.onsubmit = e => { e.preventDefault(); this.busy ? this.abort && this.abort.abort() : this.ask(); };
    this.input.addEventListener("keydown", e => { if (e.key === "Enter" && !e.shiftKey && !e.isComposing) { e.preventDefault(); this.ask(); } });
    // links inside answers open notes in Obsidian
    this.registerDomEvent(this.list, "click", e => {
      const a = e.target.closest("a.internal-link, a.brain-src");
      if (!a) return;
      e.preventDefault();
      const href = a.getAttribute("data-path") || a.getAttribute("data-href") || a.getAttribute("href");
      if (href) this.plugin.openNote(/\.md$/.test(href) ? href : href + ".md");
    });
    this.render();
  }

  async refreshModels() {
    let st;
    try { st = await this.plugin.api("GET", "chat/status"); } catch (e) { st = { backends: [], claude: { models: [] } }; }
    const has = n => st.backends.some(b => b.name === n);
    const opts = [["auto", ["Auto", [...(st.conns || []).filter(c => c.auto).map(c => c.label), ...[["pc", "PC"], ["laptop", "mini PC"], ["nas", "NAS"]].filter(([n]) => has(n)).map(([, l]) => l)].join(", else ")].filter(Boolean).join(" (") + (st.backends.length || (st.conns || []).some(c => c.auto) ? ")" : "")]];
    const nas = st.backends.find(b => b.name === "nas");
    for (const [name, icon, label] of [["pc", "🖥", "PC"], ["laptop", "💻", "Mini PC"]]) {
      const c = st.backends.find(b => b.name === name); if (!c) continue;
      for (const m of c.models || []) opts.push([name + ":" + m, icon + " " + m.split("/").pop() + (has("pc") && has("laptop") ? " · " + label : "")]);
      if (!(c.models || []).length) opts.push([name, icon + " " + label + (c.up ? "" : " (off)")]);
    }
    if (nas) opts.push(["nas", "🗄 NAS · " + String(nas.model || "").split("/").pop()]);
    for (const m of st.claude?.models || []) opts.push(["claude:" + m.id, "☁️ " + m.name]);
    const cur = this.plugin.settings.backend || "auto";
    if (!opts.some(([v]) => v === cur)) opts.push([cur, cur.replace(/^\w+:/, "") + " (unavailable)"]);
    this.modelSel.empty();
    for (const [v, l] of opts) { const o = this.modelSel.createEl("option", { text: l, attr: { value: v } }); if (v === cur) o.selected = true; }
    this.renderCloudNote();
  }

  paintWeb() {
    if (!this.webBtn) return;
    this.webBtn.style.display = this.plugin.webOk ? "" : "none";
    this.webBtn.toggleClass("is-on", !!this.plugin.settings.web);
    this.webBtn.setAttr("aria-pressed", String(!!this.plugin.settings.web));
    if (this.teachBtn) {
      this.teachBtn.toggleClass("is-on", !!this.plugin.settings.teach);
      this.teachBtn.setAttr("aria-pressed", String(!!this.plugin.settings.teach));
      if (this.input) this.input.placeholder = this.plugin.settings.teach ? "What to learn?" : "Ask your brain…";
    }
  }

  renderCloudNote() {
    const cloud = (this.plugin.settings.backend || "").startsWith("claude:");
    this.cloudNote.setText(cloud ? "☁️ Claude is a cloud AI: it sees only 🌐 normal notes, never 🏠 local or 🔒 private ones." : "");
  }

  async addPics(files) {
    for (const f of files.filter(f => f.type.startsWith("image/")).slice(0, 4 - this.pics.length)) {
      try { this.pics.push(await shrinkImage(f)); } catch (e) { new Notice("🧠 " + e.message); }
    }
    this.renderThumbs();
  }

  renderThumbs() {
    this.thumbs.empty();
    for (const p of this.plugin.pins) {
      const chip = this.thumbs.createDiv({ cls: "brain-pin", attr: { title: p } });
      chip.createSpan({ text: "📌 " }).createSpan({ text: p.startsWith("pdf:") ? "PDF" : p.split("/").pop().replace(/\.md$/, ""), cls: "brain-own" });
      chip.createEl("button", { text: "×", attr: { type: "button", "aria-label": "Unpin" } }).onclick = () => {
        this.plugin.pins = this.plugin.pins.filter(x => x !== p); this.renderThumbs(); if (this.plugin.chat.length) this.plugin.storeChat();
      };
    }
    this.pics.forEach((u, i) => {
      const t = this.thumbs.createDiv("brain-th");
      t.createEl("img", { attr: { src: u, alt: "attached picture" } });
      const x = t.createEl("button", { text: "×", attr: { type: "button", "aria-label": "Remove" } });
      x.onclick = () => { this.pics.splice(i, 1); this.renderThumbs(); };
    });
  }

  async render() {
    const msgs = this.plugin.chat;
    if (this.pinsShown !== this.plugin.pins.join()) { this.pinsShown = this.plugin.pins.join(); this.renderThumbs(); }
    this.list.empty();
    if (!msgs.length) {
      const e = this.list.createDiv("brain-empty");
      e.createEl("h4", { text: "Chat with your brain" });
      e.createEl("p", { text: "It reads your notes and memories first, using the AI on your PC or NAS." });
      for (const t of ["What do you know about me?", "What should I focus on today?", "Summarise my recent notes"]) {
        const b = e.createEl("button", { text: t, cls: "brain-suggest" });
        b.onclick = () => { this.input.value = t; this.ask(); };
      }
      return;
    }
    for (let i = 0; i < msgs.length; i++) {
      const m = msgs[i];
      const row = this.list.createDiv("brain-msg " + (m.role === "user" ? "is-user" : "is-ai"));
      if (m.role === "user") {
        const bub = row.createDiv({ cls: "brain-bubble" });
        if (m.images?.length) { const ps = bub.createDiv("brain-pics"); m.images.forEach(u => ps.createEl("img", { attr: { src: u, alt: "" } })); }
        else if (m.pics) bub.createDiv({ cls: "brain-pics", text: `🖼 ${m.pics} picture${m.pics > 1 ? "s" : ""}` });
        bub.createSpan({ text: m.content, cls: "brain-own" });
        if (!this.busy && i === msgs.length - 2) this.actions(row, [["✏️ Edit", "Edit this message and ask again", () => this.editLast()]]);
        continue;
      }
      if (m.via) row.createDiv({ cls: "brain-via", text: m.via });
      for (const t of m.tools || []) row.createDiv({ cls: "brain-tool", text: t });
      const { think, answer } = splitThink(m.content || "");
      const th = (m.think || "") + think;
      if (th) { const d = row.createEl("details", { cls: "brain-think" }); d.createEl("summary", { text: "Thinking…" }); d.createDiv({ text: th }); }
      const md = row.createDiv("brain-md");
      if (answer) {
        if (MarkdownRenderer.render) await MarkdownRenderer.render(this.app, answer, md, "", this);
        else await MarkdownRenderer.renderMarkdown(answer, md, "", this);
      }
      if (this.busy && i === msgs.length - 1) md.addClass("is-live");
      if (m.error) row.createDiv({ cls: "brain-error", text: m.error });
      if (m.sources && m.sources.length) {
        const s = row.createDiv("brain-sources");
        for (const src of m.sources) s.createEl("a", { text: "📄 ", cls: "brain-src", attr: { "data-path": src.path, href: "#" } }).createSpan({ text: src.title, cls: "brain-own" });
      }
      if (m.speed) row.createDiv({ cls: "brain-tool", text: `⚡ ${m.speed.tps ? Math.round(m.speed.tps) + " tokens/s · " : ""}started in ${m.speed.first} s` });
      if (m.cut && !(this.busy && i === msgs.length - 1)) row.createDiv({ cls: "brain-tool", text: "✂️ The answer was cut off: the AI ran out of room." });
      if (!this.busy) {
        const last = i === msgs.length - 1 && i > 0;
        this.actions(row, [
          last && m.cut && ["▶ Continue", "Carry on with this answer", () => this.answer(m)],
          answer && ["📋 Copy", "Copy the answer", async () => { await navigator.clipboard.writeText(answer.trim()); new Notice("🧠 Copied"); }],
          answer && ["💾 Save", "Save this answer as a note", async () => {
            const u = msgs[i - 1];
            try { const r = await this.plugin.api("POST", "chat/save-answer", { question: u?.role === "user" ? u.content : "", answer, via: m.via, sources: m.sources }); new Notice("🧠 Saved → " + r.path + (r.local ? " (local: only your own AIs see it)" : "")); }
            catch (e) { new Notice("🧠 " + e.message); }
          }],
          last && ["🔄 Try again", "Ask again, with the AI picked at the top", () => this.retryLast()]]);
      }
    }
    if (!this.busy && msgs.length >= 2 && (this.memAsked || 0) < msgs.length && msgs[msgs.length - 1].content) {
      const b = this.list.createEl("button", { text: "💡 Remember anything from this chat?", cls: "brain-suggest" });
      b.onclick = () => this.suggestMemories(b);
    }
    this.list.scrollTop = this.list.scrollHeight;
  }

  async suggestMemories(btn) {
    btn.disabled = true; btn.setText("Thinking…");
    const msgs = this.plugin.chat;
    const sources = [...new Set(msgs.flatMap(m => (m.sources || []).map(s => s.path)))];
    try {
      const { suggestions } = await this.plugin.api("POST", "chat/memories", {
        messages: msgs.map(m => ({ role: m.role, content: m.role === "assistant" ? splitThink(m.content).answer : m.content })), sources });
      this.memAsked = msgs.length; this.render();
      if (!suggestions.length) { new Notice("🧠 Nothing new worth remembering in this chat."); return; }
      new MemoryModal(this.plugin, suggestions).open();
    } catch (e) { btn.disabled = false; btn.setText("💡 Remember anything from this chat?"); new Notice("🧠 " + e.message); }
  }

  actions(row, list) {
    const box = row.createDiv("brain-acts");
    for (const [text, title, fn] of list.filter(Boolean)) box.createEl("button", { text, attr: { title } }).onclick = fn;
  }

  lastPair() {
    const c = this.plugin.chat, user = c[c.length - 2], ai = c[c.length - 1];
    return !this.busy && user?.role === "user" && ai?.role === "assistant" ? { user, ai } : null;
  }

  // Asking again runs the tools again, so say so when the last answer saved something.
  mayRepeat(ai) {
    const writes = ["remember", "journal", "add_task", "build_wiki", "save_page", "watch_page", "video_to_note", "save_flashcards", "call_api"];
    return !(ai.did || []).some(n => writes.includes(n)) || confirm("That answer also saved or changed something. Asking again may do it twice. Go on?");
  }

  retryLast() {
    const p = this.lastPair(); if (!p) return;
    if (p.user.pics && !p.user.images) { new Notice("🧠 The picture isn't kept, so add it again and ask."); return; }
    if (!this.mayRepeat(p.ai)) return;
    this.plugin.chat.pop(); this.memAsked = 0; this.answer();
  }

  editLast() {   // back into the box: the old message goes when the new one is sent
    const p = this.lastPair(); if (!p) return;
    this.editing = p.user; this.input.value = p.user.content; this.pics = [...(p.user.images || [])]; this.renderThumbs(); this.input.focus();
    new Notice("🧠 Change your message and send it. Empty the box to leave it as it was.");
  }

  async ask() {
    const text = this.input.value.trim();
    if (this.busy) return;
    if (!text && !this.pics.length) { this.editing = null; return; }
    if (!this.plugin.base()) { new Notice("🧠 Add your brain's address and token in Settings → Brain first."); return; }
    const chat = this.plugin.chat, p = this.lastPair();
    if (this.editing && p && p.user === this.editing) {
      if (!this.mayRepeat(p.ai)) return;
      chat.splice(-2); this.memAsked = 0;
    }
    this.editing = null; this.input.value = "";
    const pics = this.pics.splice(0);
    this.renderThumbs();
    chat.push(pics.length ? { role: "user", content: text, images: pics } : { role: "user", content: text });
    await this.answer();
  }

  // Answer the last message. `more`: an answer that was cut off, to carry on with.
  async answer(more) {
    if (this.busy) return;
    const chat = this.plugin.chat;
    let ai = more, lead = false;
    if (more) {   // the last word may be half a word: drop it, the AI writes it again
      more.content = more.content.replace(/(\s)\S{1,40}$/, "$1"); more.cut = false; more.error = ""; lead = true;
    } else { ai = { role: "assistant", content: "", think: "", tools: [], did: [], sources: [] }; chat.push(ai); }
    const job = hex(12);
    this.busy = true; this.send.setText("Stop"); this.abort = new AbortController();
    let pending = false;
    const paint = () => { if (!pending) { pending = true; window.requestAnimationFrame(() => { pending = false; this.render(); }); } };
    const toolText = (name, a) => ({
      search_chats: "💬 Looked through your other chats", search_brain: `🔎 Searched your brain for “${a.query || ""}”`, read_note: `📄 Read ${a.path || "a note"}`,
      remember: `💾 Remembered: ${a.fact || ""}`, journal: "📓 Added to journal", add_task: `☑ Added task: ${a.text || ""}`,
      list_tasks: "☑ Looked at your tasks", connections: `🕸️ Looked at connections of ${a.path || ""}`, linked: `🔗 Looked at what ${a.path || "a note"} is linked to`, briefing: `📋 Gathered a briefing on ${a.topic || ""}`, use_skill: `🧰 Used the ${a.name || ""} skill`,
      web_search: `🌐 Searched the web for “${a.query || ""}”`, save_flashcards: `🃏 Saved ${(a.cards || []).length || ""} flashcards to 🎓 Study`, read_page: `📄 Read ${(String(a.url || "").match(/^\w+:\/\/([^/?#]+)/) || [, a.url || "a page"])[1]}`, get_weather: `🌦 Checked the weather${a.place ? " in " + a.place : ""}`, save_page: `💾 Saved ${a.url || "a page"}`, build_wiki: `📚 Built wiki pages from ${a.path || "a source"}`, watch_page: `👁 Watching ${a.url || "a page"}`, video_to_note: `🎬 Making notes from ${a.url || "a video"}`,
      exchange_rate: `💱 Checked ${a.base || ""} → ${a.to || ""}`, crypto_price: `₿ Checked ${a.coins || ""} prices`,
      wikipedia: `📚 Looked up “${a.query || ""}” on Wikipedia`, anime_info: `🎌 Looked up ${a.kind === "season" ? "this season's anime" : "“" + (a.query || "") + "” on MyAnimeList"}`, sun_times: `🌅 Checked sun times${a.place ? " for " + a.place : ""}${a.date ? " on " + a.date : ""}`, define_word: `📖 Looked up “${a.word || ""}”`,
      call_api: `🔌 Asked ${a.name || "an API"}${a.path ? " " + a.path : ""}`,
    }[name] || "🛠️ " + name);
    try {
      const sent = more ? chat.slice() : chat.slice(0, -1), lastIx = sent.length - 1;  // only the newest message carries its pictures
      const history = sent.map((m, i) => ({ role: m.role, content: m.role === "assistant" ? splitThink(m.content).answer : m.content,
                                             ...(i === lastIx && m.images ? { images: m.images } : {}) }));
      await this.plugin.chatStream(history, ev => {
        if (ev.type === "backend") ai.via = `${ev.label} · ${String(ev.model).split("/").pop()}`;
        else if (ev.type === "sources") ai.sources = more ? [...ai.sources || [], ...ev.items.filter(x => !(ai.sources || []).some(y => y.path === x.path))] : ev.items;
        else if (ev.type === "text") { const t = lead ? ev.text.replace(/^ +/, "") : ev.text; if (t) lead = false; ai.content += t; }
        else if (ev.type === "cut") ai.cut = true;
        else if (ev.type === "speed") ai.speed = { first: ev.first, tps: ev.tps };
        else if (ev.type === "pins_hidden") ai.tools.push(`🔒 This AI may not see your pinned ${ev.titles.map(t => `“${t}”`).join(", ")}`);
        else if (ev.type === "think") ai.think = (ai.think || "") + ev.text;
        else if (ev.type === "tool") { (ai.did = ai.did || []).push(ev.name); ai.tools.push(toolText(ev.name, ev.args || {})); }
        else if (ev.type === "trimmed") ai.tools.push(`✂️ Left out the ${ev.count} oldest message${ev.count > 1 ? "s" : ""} so this long chat fits the AI's memory`);
        else if (ev.type === "error") ai.error = ev.message;
        paint();
      }, this.abort.signal, more, job);
    } catch (e) {
      ai.error = e.name === "AbortError" ? (ai.content ? "" : "Stopped.") : e.message;
    } finally {
      this.busy = false; this.abort = null; this.send.setText("Send");
      if (!ai.content && !ai.error) ai.error = "No answer came back.";
      this.render();
      if (chat === this.plugin.chat) this.plugin.storeChat(job);
    }
  }
}

/* ------------------------------------------------------------------ past chats */
class ChatsModal extends Modal {
  constructor(plugin, chats) { super(plugin.app); this.plugin = plugin; this.chats = chats; }
  onOpen() { keepDrawn(this.modalEl); this.titleEl.setText("🕘 Your chats"); this.paint(); }
  paint() {
    const c = this.contentEl; c.empty();
    const box = c.createEl("input", { cls: "brain-find", attr: { type: "search", placeholder: "Search your chats…" } });
    box.value = this.find || "";
    box.oninput = () => {
      this.find = box.value; clearTimeout(this.timer);
      this.timer = setTimeout(async () => {
        const f = this.find;
        try { const r = await this.plugin.api("GET", "chats?find=" + encodeURIComponent(f)); if (f === this.find) { this.chats = r.chats; this.paint(); this.contentEl.querySelector(".brain-find").focus(); } }
        catch (e) { new Notice("🧠 " + e.message); }
      }, 300);
    };
    if (!this.chats.length) { c.createEl("p", { text: this.find ? "No chat has all of those words." : "No saved chats yet. Chats are kept automatically after each answer." }); return; }
    const list = c.createDiv("brain-chats");
    for (const ch of this.chats) {
      const row = list.createDiv("brain-chat-row" + (ch.id === this.plugin.chatId ? " is-current" : ""));
      const open = row.createEl("button", { cls: "brain-chat-open" });
      open.createDiv({ text: ch.title, cls: "brain-result-title" });
      open.createDiv({ text: `${new Date(ch.updated * 1000).toLocaleString()} · ${ch.preview}`, cls: "brain-result-snip" });
      open.onclick = async () => { try { await this.plugin.openChat_(ch.id); this.close(); } catch (e) { new Notice("🧠 " + e.message); } };
      const del = row.createEl("button", { text: "🗑", attr: { title: "Delete for good", "aria-label": "Delete" } });
      del.onclick = async () => {
        if (!confirm(`Delete “${ch.title}” for good? It can't be undone.`)) return;
        try {
          await this.plugin.api("DELETE", "chats?id=" + encodeURIComponent(ch.id));
          this.chats = this.chats.filter(x => x.id !== ch.id);
          if (ch.id === this.plugin.chatId) {
            this.plugin.chat = []; this.plugin.chatId = null; this.plugin.chatVer = 0; this.plugin.pins = [];
            this.plugin.app.workspace.getLeavesOfType(VIEW).forEach(l => l.view.render && l.view.render());
          }
          new Notice("🧠 Chat deleted"); this.paint();
        } catch (e) { new Notice("🧠 " + e.message); }
      };
    }
    c.createEl("p", { cls: "brain-fix", text: "Chats are kept on your NAS. 🗑 deletes one for good; older backups on your NAS can still hold it for about 10 weeks." });
  }
  onClose() { this.contentEl.empty(); }
}

/* ------------------------------------------------------------------ search by meaning */
class SearchModal extends SuggestModal {
  constructor(plugin) {
    super(plugin.app); this.plugin = plugin;
    this.setPlaceholder("Search your brain by meaning… (e.g. “money stuff”)");
    this.emptyStateText = "Type to search";
    this.lookup = debounce(async q => {
      try { return (await plugin.api("GET", "search?q=" + encodeURIComponent(q) + "&n=20")).results; }
      catch (e) { new Notice("🧠 " + e.message); return []; }
    }, 250);
  }
  async getSuggestions(q) { return q.trim().length < 2 ? [] : await this.lookup(q); }
  renderSuggestion(r, el) {
    el.addClass("brain-result");
    el.createDiv({ text: r.title, cls: "brain-result-title" });
    el.createDiv({ text: (r.snippet || "").replace(/\*\*/g, ""), cls: "brain-result-snip" });
    el.createDiv({ text: r.path + (r.score != null ? ` · ${Math.round(r.score * 100)}% match` : ""), cls: "brain-result-path" });
  }
  onChooseSuggestion(r) { this.plugin.openNote(r.path); }
}

class ListModal extends SuggestModal {
  constructor(plugin, title, items) { super(plugin.app); this.plugin = plugin; this.items = items; this.setPlaceholder(title); this.emptyStateText = "Nothing connected yet"; }
  getSuggestions(q) { q = q.toLowerCase(); return this.items.filter(i => i.title.toLowerCase().includes(q)); }
  renderSuggestion(i, el) { el.createDiv({ text: i.title }); el.createDiv({ text: i.note, cls: "brain-result-path" }); }
  onChooseSuggestion(i) { this.plugin.openNote(i.path); }
}

class PinModal extends SuggestModal {
  constructor(plugin, onPick) { super(plugin.app); this.onPick = onPick; this.setPlaceholder("Pin which note?"); }
  getSuggestions(q) {
    q = q.toLowerCase();
    return this.app.vault.getMarkdownFiles().filter(f => f.path.toLowerCase().includes(q)).sort((a, b) => b.stat.mtime - a.stat.mtime).slice(0, 50);
  }
  renderSuggestion(f, el) { el.createDiv({ text: f.basename }); el.createDiv({ text: f.path, cls: "brain-result-path" }); }
  onChooseSuggestion(f) { this.onPick(f.path); }
}

class TextModal extends Modal {
  constructor(app, title, placeholder, onSubmit) { super(app); this.title = title; this.placeholder = placeholder; this.onSubmit = onSubmit; }
  onOpen() {
    this.titleEl.setText(this.title);
    const ta = this.contentEl.createEl("textarea", { cls: "brain-textarea", attr: { placeholder: this.placeholder, rows: "4" } });
    new Setting(this.contentEl).addButton(b => b.setButtonText("Save").setCta().onClick(async () => {
      const v = ta.value.trim(); if (!v) return;
      try { await this.onSubmit(v); this.close(); } catch (e) { new Notice("🧠 " + e.message); }
    }));
    ta.focus();
  }
  onClose() { this.contentEl.empty(); }
}

class HistoryModal extends Modal {
  constructor(plugin, path, versions) { super(plugin.app); this.plugin = plugin; this.path = path; this.versions = versions; }
  onOpen() {
    this.titleEl.setText("History: " + this.path.split("/").pop().replace(/\.md$/, ""));
    this.modalEl.addClass("brain-wide");
    const list = this.contentEl.createDiv("brain-vers");
    const view = this.contentEl.createDiv();
    view.createEl("p", { text: "Pick a version to see how it differs from the note now.", cls: "brain-fix" });
    this.versions.forEach((v, i) => {
      const b = list.createEl("button", { cls: "brain-ver" });
      b.createSpan({ text: new Date(v.ts * 1000).toLocaleString() + (i === 0 ? " · latest" : ""), cls: "brain-when" });
      b.createSpan({ text: v.event, cls: "brain-ev" });
      b.createSpan({ text: "+" + v.added, cls: "brain-plus" });
      b.createSpan({ text: "−" + v.removed, cls: "brain-minus" });
      b.onclick = async () => {
        list.querySelectorAll(".brain-ver").forEach(x => x.removeClass("is-on")); b.addClass("is-on");
        view.empty();
        try {
          const d = await this.plugin.api("GET", "history/version?id=" + v.id);
          if (d.same) { view.createEl("p", { text: "This version is the same as the note now.", cls: "brain-fix" }); return; }
          const pre = view.createDiv("brain-diff");
          for (const l of d.diff) pre.createDiv({ text: l || " ", cls: l.startsWith("+") ? "is-add" : l.startsWith("-") ? "is-rem" : l.startsWith("@@") ? "is-hunk" : "" });
          view.createEl("p", { text: "Green = only in this version · red = only in the note now.", cls: "brain-fix" });
          new Setting(view).addButton(x => x.setButtonText("Restore this version").setCta().onClick(async () => {
            try { await this.plugin.api("POST", "history/restore", { id: v.id }); new Notice("🧠 Restored. The text before is kept in history too."); this.close(); }
            catch (e) { new Notice("🧠 " + e.message); }
          }));
        } catch (e) { new Notice("🧠 " + e.message); }
      };
    });
  }
  onClose() { this.contentEl.empty(); }
}

class DeletedModal extends SuggestModal {
  constructor(plugin, notes) { super(plugin.app); this.plugin = plugin; this.notes = notes; this.setPlaceholder("Pick a deleted note to bring back"); }
  getSuggestions(q) { q = q.toLowerCase(); return this.notes.filter(n => (n.title + n.path).toLowerCase().includes(q)); }
  renderSuggestion(n, el) {
    const t = el.createDiv();
    if (n.level) t.createSpan({ text: n.level === 2 ? "🔒 " : "🏠 " });
    t.createSpan({ text: n.title, cls: "brain-own" }); drawIcons(el);
    el.createDiv({ text: `${n.path} · deleted ${new Date(n.deleted * 1000).toLocaleString()}`, cls: "brain-result-path" });
  }
  async onChooseSuggestion(n) {
    try { await this.plugin.api("POST", "history/restore", { id: n.version }); new Notice("🧠 Restored " + n.title); setTimeout(() => this.plugin.openNote(n.path), 1500); }
    catch (e) { new Notice("🧠 " + e.message); }
  }
}

class MemoryModal extends Modal {
  constructor(plugin, items) { super(plugin.app); this.plugin = plugin; this.items = items; }
  onOpen() {
    keepDrawn(this.modalEl); this.titleEl.setText("💡 Remember these?");
    this.contentEl.createEl("p", { text: "Facts your AI noticed about you. Tick the ones to keep.", cls: "brain-fix" });
    const boxes = this.items.map(it => {
      const row = this.contentEl.createEl("label", { cls: "brain-mem" });
      const cb = row.createEl("input", { attr: { type: "checkbox" } }); cb.checked = true;
      row.createSpan({ text: " " + it.text, cls: "brain-own" });
      if (it.privacy === "local") row.createSpan({ text: "🏠" });
      return [cb, it];
    });
    new Setting(this.contentEl).addButton(b => b.setButtonText("Remember").setCta().onClick(async () => {
      const picked = boxes.filter(([cb]) => cb.checked).map(([, it]) => it);
      try {
        for (const it of picked) await this.plugin.api("POST", "remember", { text: it.text, privacy: it.privacy === "local" ? "local" : null });
        new Notice(`🧠 Remembered ${picked.length}`); this.close();
      } catch (e) { new Notice("🧠 " + e.message); }
    }));
  }
  onClose() { this.contentEl.empty(); }
}

class StatusModal extends Modal {
  constructor(app, checks) { super(app); this.checks = checks; }
  onOpen() {
    keepDrawn(this.modalEl); this.titleEl.setText("Brain status");
    const icon = { ok: "✅", warn: "⚠️", fail: "❌" };
    for (const c of this.checks) {
      const row = this.contentEl.createDiv("brain-check");
      row.createSpan({ text: icon[c.status] + " " });
      row.createEl("b", { text: c.name + ": " });
      row.createSpan({ text: c.detail });
      if (c.fix) row.createDiv({ cls: "brain-fix", text: "💡 " + c.fix });
    }
  }
  onClose() { this.contentEl.empty(); }
}

/* ------------------------------------------------------------------ settings */
class BrainSettings extends PluginSettingTab {
  constructor(app, plugin) { super(app, plugin); this.plugin = plugin; }
  display() {
    const el = this.containerEl; el.empty();
    el.createEl("p", { text: "Connect to your brain server (on your NAS). The installer printed the address and token when you set it up." });
    new Setting(el).setName("Brain address").setDesc("For example http://192.168.1.20:8765. Away from home, use the NAS's Tailscale address.")
      .addText(t => t.setPlaceholder("http://<nas-ip>:8765").setValue(this.plugin.settings.url)
        .onChange(async v => { this.plugin.settings.url = v.trim(); await this.plugin.saveSettings(); }));
    new Setting(el).setName("Token").setDesc("Your BRAIN_TOKEN. Stored in this vault's plugin settings.")
      .addText(t => { t.inputEl.type = "password"; t.setValue(this.plugin.settings.token)
        .onChange(async v => { this.plugin.settings.token = v.trim(); await this.plugin.saveSettings(); }); });
    new Setting(el).setName("Which AI answers in Brain Chat").setDesc("Pick it at the top of the Brain Chat panel: Auto, any model on your PC, the NAS, or Claude (cloud, if set up).");
    new Setting(el).setName("Test the connection").addButton(b => b.setButtonText("Test").onClick(async () => {
      try { const i = await this.plugin.api("GET", "info"); new Notice(`🧠 Connected to brain ${i.version}` + (i.chat ? " · Brain Chat ready" : "")); }
      catch (e) { new Notice("🧠 " + e.message, 8000); }
    }));
  }
}

module.exports = BrainPlugin;
