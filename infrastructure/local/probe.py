"""Kiểm tra ACL với hai kết nối AMQP thật, không dùng quyền quản trị."""
from contextlib import closing
from secrets import token_hex

import pika


def connect(username, password):
    return pika.BlockingConnection(pika.ConnectionParameters(
        host='127.0.0.1', port=15673, virtual_host='cc-local',
        credentials=pika.PlainCredentials(username, password),
        blocked_connection_timeout=10, socket_timeout=5))


def denied(connection, operation, label):
    channel = connection.channel()
    try:
        operation(channel)
    except pika.exceptions.ChannelClosedByBroker as error:
        if error.reply_code != 403:
            raise
        print('OK AMQP 403', label)
    else:
        raise RuntimeError('Unexpected permission: ' + label)


def check_amqp(cfg):
    exchange, queue = 'cc.local.probe', 'cc.local.probe.jobs'
    with closing(connect('submission', cfg['CC_PUBLISH'])) as producer, \
            closing(connect('judging', cfg['CC_CONSUME'])) as consumer:
        message = token_hex(16).encode()
        publisher = producer.channel()
        publisher.confirm_delivery()
        publisher.basic_publish(exchange, 'probe', message, mandatory=True)
        reader = consumer.channel()
        for _ in range(100):
            method, _, payload = reader.basic_get(queue, auto_ack=False)
            if not method:
                raise RuntimeError('Missing probe message')
            reader.basic_ack(method.delivery_tag)
            if payload == message:
                break
        else:
            raise RuntimeError('Probe mismatch')
        print('OK AMQP publisher confirm, consume, ack')

        def publish(channel):
            channel.confirm_delivery()
            channel.basic_publish(exchange, 'probe', message, mandatory=True)

        denied(producer, lambda ch: ch.basic_get(queue), 'Submission read')
        denied(consumer, publish, 'Judging write')
        for connection in (producer, consumer):
            denied(connection, lambda ch: ch.queue_declare(queue, durable=True), 'configure')
