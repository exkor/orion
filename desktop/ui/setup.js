"use strict";

const { invoke } = window.__TAURI__.core;
const $ = (id) => document.getElementById(id);

$("form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const button = e.submitter;
  button.disabled = true;
  $("msg").textContent = "Connecting…";
  $("msg").className = "hint";
  try {
    // On success the app opens the bot's page in this window.
    await invoke("connect", { address: $("address").value, token: $("token").value });
  } catch (err) {
    $("msg").textContent = String(err);
    $("msg").className = "hint bad";
    button.disabled = false;
  }
});
