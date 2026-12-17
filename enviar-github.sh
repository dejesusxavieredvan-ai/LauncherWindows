#!/data/data/com.termux/files/usr/bin/bash
# Envia o projeto para o GitHub e dispara o build do APK
set -e
cd "$(dirname "$0")"
read -p "Seu usuario do GitHub: " U
read -p "Nome do repositorio (ja criado, vazio): " R
read -s -p "Token do GitHub (permissoes repo e workflow): " T; echo
git init -q 2>/dev/null || true
git add -A
git -c user.name="$U" -c user.email="$U@users.noreply.github.com" commit -qm "launcher windows" || true
git branch -M main
git push -f "https://$U:$T@github.com/$U/$R.git" main
echo
echo "Pronto! Abra https://github.com/$U/$R/actions , espere o build terminar e baixe o APK em 'Artifacts'."
