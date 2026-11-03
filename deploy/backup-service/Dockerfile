FROM postgres:16-alpine
RUN apk add --no-cache gnupg
COPY backup-loop.sh restore.sh /usr/local/bin/
RUN chmod 755 /usr/local/bin/backup-loop.sh /usr/local/bin/restore.sh
USER postgres
ENTRYPOINT ["/usr/local/bin/backup-loop.sh"]
