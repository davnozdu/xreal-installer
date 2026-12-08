# "Fresh" XREAL One Pro as the installer sees it after the root firmware:
# busybox ash, dropbear with root/Xreal#Root26, the vendor boot hook file and
# /usrdata with only the Pilot package - nothing of ours yet.
FROM alpine:3.20
RUN apk add --no-cache dropbear openssh-client-default \
 && echo 'root:Xreal#Root26' | chpasswd && rm -f /etc/services \
 && mkdir -p /etc/dropbear /usr/usrdata/bin /usrdata/pilot/bin /usrdata/bin /etc/services/pilot /media_data \
 && printf '#!/bin/sh\n# vendor hook (stand-in)\n# test_mpp_vio 15 0 &\n' > /usr/usrdata/run.sh \
 && echo 2.0.0.20260920102250 > /usrdata/pilot/pilot_version.txt \
 && printf 'usb[01] 0:0 660\n' > /etc/mdev.conf
EXPOSE 22
CMD ["dropbear", "-F", "-E", "-R", "-p", "2222"]
