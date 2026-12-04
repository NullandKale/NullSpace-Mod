package com.nullandkale.nullspace.gameplay.travel;

/** A block entity whose world registration must wait until all transferred data has been restored. */
public interface TransferredBlockEntity
{
    void nullspace$afterTransferLoad();
}
