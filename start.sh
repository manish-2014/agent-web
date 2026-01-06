#!/bin/bash

file_path="/home/manish/projects/devops/environment-center/APIKeysForLLMs/.env"



# Read each line in the file and export the key-value pair as an environment variable
while IFS='=' read -r key value; do
  # Export the key-value pair as an environment variable
  export "$key"="$value"
done < "$file_path"


clear
lein do clean, compile


#lein trampoline  with-profile localqa1 ring server
lein trampoline  with-profile localqa1 run
